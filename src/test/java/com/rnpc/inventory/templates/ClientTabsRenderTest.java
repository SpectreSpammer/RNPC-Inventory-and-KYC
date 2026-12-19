package com.rnpc.inventory.templates;

import com.rnpc.inventory.controller.ClientController;
import com.rnpc.inventory.entity.Client;
import com.rnpc.inventory.service.ClientService;
import com.rnpc.inventory.service.NotificationService;
import com.rnpc.inventory.service.RepairRecordService;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.thymeleaf.spring6.SpringTemplateEngine;
import org.thymeleaf.spring6.view.ThymeleafViewResolver;
import org.thymeleaf.templatemode.TemplateMode;
import org.thymeleaf.templateresolver.ClassLoaderTemplateResolver;

import java.text.SimpleDateFormat;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

/**
 * The Customers list's two tabs as rendered (customers batch C2): the real ClientController behind a
 * real ThymeleafViewResolver, mocked services. No Spring context, no database.
 *
 * The table rows are built in the browser, so what an archived row contains is checked in the page's
 * script: the flag the server sets, and the branches that depend on it.
 */
class ClientTabsRenderTest {

    private final ClientService clientService = mock(ClientService.class);
    private final RepairRecordService repairService = mock(RepairRecordService.class);
    private final MockMvc mvc;

    private final Authentication admin = new UsernamePasswordAuthenticationToken(
            "admin@example.com", "n/a", List.of(new SimpleGrantedAuthority("ROLE_ADMIN")));

    ClientTabsRenderTest() throws Exception {
        ClassLoaderTemplateResolver templates = new ClassLoaderTemplateResolver();
        templates.setPrefix("templates/");
        templates.setSuffix(".html");
        templates.setTemplateMode(TemplateMode.HTML);
        templates.setCharacterEncoding("UTF-8");
        SpringTemplateEngine engine = new SpringTemplateEngine();
        engine.setTemplateResolver(templates);
        ThymeleafViewResolver views = new ThymeleafViewResolver();
        views.setTemplateEngine(engine);
        views.setCharacterEncoding("UTF-8");

        mvc = MockMvcBuilders.standaloneSetup(
                        new ClientController(clientService, repairService, mock(NotificationService.class), mock(com.rnpc.inventory.service.UserService.class)))
                .setViewResolvers(views).build();

        when(clientService.getActiveClients()).thenReturn(List.of(client(1, "Nand Test", null), client(2, "robin", null)));
        when(clientService.getArchivedClients()).thenReturn(List.of(client(3, "nami san", "2026-11-03")));
    }

    private static Client client(long id, String name, String archivedOn) throws Exception {
        Client c = new Client();
        c.setClientId(id);
        c.setFullName(name);
        if (archivedOn != null) {
            c.setArchivedAt(new SimpleDateFormat("yyyy-MM-dd").parse(archivedOn));
        }
        return c;
    }

    private String render(String url) throws Exception {
        return mvc.perform(get(url).principal(admin)).andReturn().getResponse().getContentAsString();
    }

    /** The tab link that carries this label: its whole opening tag. */
    private static String tab(String html, String label) {
        Matcher m = Pattern.compile("<a class=\"clients-tab[^>]*>(?=" + Pattern.quote(label) + "</a>)").matcher(html);
        assertTrue(m.find(), "no tab reading " + label + " in: " + html);
        return m.group();
    }

    private static int count(String text, String needle) {
        int n = 0;
        for (int i = text.indexOf(needle); i >= 0; i = text.indexOf(needle, i + needle.length())) {
            n++;
        }
        return n;
    }

    @Test
    void theNoticeAboutASharedNumberIsShownAfterASave() throws Exception {
        String notice = "Someone Else was saved. Nand Test (client #1) has the same contact number.";

        String html = mvc.perform(get("/client").principal(admin).flashAttr("sharedNumberNotice", notice))
                .andReturn().getResponse().getContentAsString();

        assertTrue(html.contains("role=\"status\">" + notice), html);
        assertFalse(render("/client").contains("has the same contact number"));
    }

    @Test
    void theActiveTabShowsBothCountsAndIsTheCurrentOne() throws Exception {
        String html = render("/client");

        String active = tab(html, "Active (2)");
        String archived = tab(html, "Archived (1)");
        assertTrue(active.contains("href=\"/client\""), active);
        assertTrue(active.contains("is-active") && active.contains("aria-current=\"page\""), active);
        assertTrue(archived.contains("href=\"/client?view=archived\""), archived);
        assertFalse(archived.contains("is-active") || archived.contains("aria-current"), archived);

        // everything the list showed before the tabs
        assertTrue(html.contains(">Newest added</option>"), html);
        assertTrue(html.contains(">Oldest</option>"), html);
        assertTrue(html.contains(">Added</th>"), html);
        assertTrue(html.contains("No clients yet"), html);
        assertFalse(html.contains("No archived customers."), html);
        assertTrue(html.contains("var ARCHIVED_VIEW = false;"), html);
    }

    @Test
    void theArchivedTabIsCurrentWithItsOwnColumnSortsAndEmptyText() throws Exception {
        String html = render("/client?view=archived");

        String active = tab(html, "Active (2)");
        String archived = tab(html, "Archived (1)");
        assertTrue(archived.contains("is-active") && archived.contains("aria-current=\"page\""), archived);
        assertFalse(active.contains("is-active") || active.contains("aria-current"), active);

        assertTrue(html.contains(">Newest archived</option>"), html);
        assertTrue(html.contains(">Oldest archived</option>"), html);
        assertFalse(html.contains(">Newest added</option>"), html);
        assertTrue(html.contains(">Archived</th>"), html);
        assertFalse(html.contains(">Added</th>"), html);
        // the header keeps its Add client button on both tabs
        assertTrue(html.contains("class=\"parts-add\" href=\"/client/create\""), html);
        assertTrue(html.contains("No archived customers."), html);
        assertFalse(html.contains("No clients yet"), html);
        assertEquals(1, count(html, "id=\"clientsEmptyAll\""), "one empty state for the script to toggle");
        assertTrue(html.contains("var ARCHIVED_VIEW = true;"), html);
        assertTrue(html.contains("Nov 3, 2026"), "the archived date is handed to the page");
    }

    @Test
    void backToCustomersGoesToTheTabTheClientIsOn() throws Exception {
        Client archived = client(3, "nami san", "2026-11-03");
        Client active = client(1, "Nand Test", null);
        when(clientService.getClientById(3L)).thenReturn(archived);
        when(clientService.getClientById(1L)).thenReturn(active);

        assertEquals("/client?view=archived", backLink(render("/client/view/3")));
        assertEquals("/client", backLink(render("/client/view/1")));
    }

    private static String backLink(String html) {
        Matcher m = Pattern.compile("<a class=\"pf-back\" href=\"([^\"]*)\">").matcher(html);
        assertTrue(m.find(), "no back link in: " + html);
        return m.group(1);
    }

    @Test
    void anArchivedRowReadsRemovedAndOffersOnlyTheViewIcon() throws Exception {
        String html = render("/client?view=archived");

        assertTrue(html.contains("function removedCell() { return node('td', 'parts-unset', 'Removed'); }"), html);
        // contact column, then address column
        assertTrue(html.contains("tr.append(ARCHIVED_VIEW ? removedCell() : textCell(c.contactNumber, 'clients-nowrap'));"), html);
        assertTrue(Pattern.compile("if \\(ARCHIVED_VIEW\\) \\{\\s*tr\\.append\\(removedCell\\(\\)\\);").matcher(html).find(), html);
        // the date cell is the archived date alone
        assertTrue(html.contains("tr.append(textCell(ARCHIVED_VIEW ? (ARCHIVED[c.id] || {}).date : c.added));"), html);

        // the archived branch appends View and returns before Edit and Delete are even created
        Matcher branch = Pattern.compile("if \\(ARCHIVED_VIEW\\) \\{\\s*acts\\.append\\(view\\);.*?return tr;\\s*\\}",
                Pattern.DOTALL).matcher(html);
        assertTrue(branch.find(), html);
        assertTrue(branch.end() < html.indexOf("var edit = node("), "Edit is built only after the archived return");
        assertTrue(branch.end() < html.indexOf("var del = node("), "Delete is built only after the archived return");
    }
}
