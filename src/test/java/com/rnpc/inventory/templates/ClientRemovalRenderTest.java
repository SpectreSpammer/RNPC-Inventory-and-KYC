package com.rnpc.inventory.templates;

import com.rnpc.inventory.controller.ClientController;
import com.rnpc.inventory.dto.ClientDeleteSummary;
import com.rnpc.inventory.entity.Client;
import com.rnpc.inventory.entity.RepairRecord;
import com.rnpc.inventory.entity.RepairRecord.RepairStatus;
import com.rnpc.inventory.entity.User;
import com.rnpc.inventory.service.ClientService;
import com.rnpc.inventory.service.NotificationService;
import com.rnpc.inventory.service.RepairRecordService;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.validation.beanvalidation.LocalValidatorFactoryBean;
import org.thymeleaf.spring6.SpringTemplateEngine;
import org.thymeleaf.spring6.view.ThymeleafViewResolver;
import org.thymeleaf.templatemode.TemplateMode;
import org.thymeleaf.templateresolver.ClassLoaderTemplateResolver;

import java.text.SimpleDateFormat;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

/**
 * The customer removal confirmation and the archived details page (customers batch D1), rendered
 * the way the app renders them: the real ClientController behind a real ThymeleafViewResolver in a
 * standalone MockMvc, with mocked services. No Spring context, no database.
 */
class ClientRemovalRenderTest {

    private static final Pattern SCRIPT_OR_STYLE =
            Pattern.compile("<script\\b.*?</script>|<style\\b.*?</style>", Pattern.CASE_INSENSITIVE | Pattern.DOTALL);
    private static final Pattern WORD_NULL = Pattern.compile("\\bnull\\b");

    private final ClientService clientService = mock(ClientService.class);
    private final RepairRecordService repairService = mock(RepairRecordService.class);
    private final MockMvc mvc;

    private final Authentication admin = new UsernamePasswordAuthenticationToken(
            "admin@example.com", "n/a", List.of(new SimpleGrantedAuthority("ROLE_ADMIN")));

    ClientRemovalRenderTest() {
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

        LocalValidatorFactoryBean validator = new LocalValidatorFactoryBean();
        validator.afterPropertiesSet();
        mvc = MockMvcBuilders.standaloneSetup(
                        new ClientController(clientService, repairService, mock(NotificationService.class), mock(com.rnpc.inventory.service.UserService.class)))
                .setValidator(validator).setViewResolvers(views).build();
    }

    // ---- Fixtures ---------------------------------------------------------------------------------

    private static Client nami(boolean linked) throws Exception {
        Client c = new Client();
        c.setClientId(12L);
        c.setFullName("nami san");
        c.setContactNumber("09172345678");
        c.setEmail("nami@example.com");
        c.setAddress("1 Grand Line");
        c.setCreatedAt(new SimpleDateFormat("yyyy-MM-dd").parse("2026-09-18"));
        if (linked) {
            User u = new User();
            u.setUsername("nami-user");
            u.setEmail("nami.account@example.com");
            c.setUser(u);
        }
        return c;
    }

    private static Client archivedNami() throws Exception {
        Client c = nami(true);
        c.setContactNumber(null);
        c.setEmail(null);
        c.setAddress(null);
        c.setArchivedAt(new SimpleDateFormat("yyyy-MM-dd").parse("2026-11-03"));
        return c;
    }

    private String render(MockHttpServletRequestBuilder request) throws Exception {
        return mvc.perform(request.principal(admin)).andReturn().getResponse().getContentAsString();
    }

    private static String visibleMarkup(String html) {
        return SCRIPT_OR_STYLE.matcher(html).replaceAll("");
    }

    private static String readable(String markup) {
        return visibleMarkup(markup).replaceAll("<[^>]*>", " ").replaceAll("\\s+", " ");
    }

    private static void assertNoNullWord(String html) {
        String visible = visibleMarkup(html);
        Matcher m = WORD_NULL.matcher(visible);
        assertFalse(m.find(), () -> "the word null appears near: "
                + visible.substring(Math.max(0, m.start() - 80), Math.min(visible.length(), m.end() + 80)));
    }

    private String details(Client client, ClientDeleteSummary summary) throws Exception {
        when(clientService.getClientById(12L)).thenReturn(client);
        when(clientService.deleteSummaryFor(client)).thenReturn(summary);
        return render(get("/client/view/12"));
    }

    // ---- The confirmation on the details page ---------------------------------------------------------

    @Test
    void theArchiveCaseNamesTheClientWhatIsDeletedWhatIsKeptAndThatTheAccountStays() throws Exception {
        String html = details(nami(true), new ClientDeleteSummary("nami san", true, 5, 3, 0, 3, 2, 0));
        String text = readable(html);

        assertTrue(html.contains("id=\"cdDeleteModal\""), html);
        assertTrue(html.contains("data-bs-target=\"#cdDeleteModal\""), html);
        assertTrue(text.contains("Delete customer"), text);
        assertTrue(text.contains("Delete nami san ?") || text.contains("Delete nami san?"), text);
        assertTrue(text.contains("This deletes 3 job orders and 2 orders."), text);
        assertTrue(text.contains("5 job orders and 3 orders are sales and will be kept under the name nami san."), text);
        assertTrue(text.contains("Their contact details and photo ID will be removed."), text);
        assertTrue(text.contains("Their sign-in account stays, and they can still see their past purchases."), text);
        // the same request as the list's modal: a POST with _method=delete to the existing route
        assertTrue(html.contains("action=\"/client/delete/12\""), html);
        assertTrue(html.contains("name=\"_method\" value=\"delete\""), html);
        assertNoNullWord(html);
    }

    @Test
    void theNoSalesCaseSaysTheCustomerAndTheirJobOrdersAreDeleted() throws Exception {
        String text = readable(details(nami(false), new ClientDeleteSummary("nami san", false, 0, 0, 0, 2, 0, 0)));

        assertTrue(text.contains("This deletes the customer and 2 job orders."), text);
        assertFalse(text.contains("will be kept"), text);
        assertFalse(text.contains("sign-in account stays"), text);
    }

    @Test
    void aLinkedAccountWithNoSalesOnlySaysTheAccountStays() throws Exception {
        String text = readable(details(nami(true), new ClientDeleteSummary("nami san", true, 0, 0, 0, 1, 0, 0)));

        assertTrue(text.contains("This deletes the customer and 1 job order."), text);
        assertTrue(text.contains("Their sign-in account stays."), text);
        assertFalse(text.contains("past purchases"), text);
    }

    @Test
    void theDeleteButtonIsSetApartFromTheOtherThreeAtTheEndOfTheRow() throws Exception {
        String html = details(nami(false), new ClientDeleteSummary("nami san", false, 0, 0, 0, 0, 0, 0));

        int edit = html.indexOf("href=\"/client/edit/12\"");
        int add = html.indexOf("href=\"/repair/create?clientId=12\"");
        int view = html.indexOf("href=\"/repair?clientId=12\"");
        int sep = html.indexOf("cd-actions-sep");
        int delete = html.indexOf("cd-btn cd-btn-danger");
        assertTrue(edit > 0 && edit < add && add < view && view < sep && sep < delete, html);
    }

    // ---- The confirmation's buttons are styled, the same on both pages ----------------------------------

    private static final String CANCEL_BUTTON =
            "<button type=\"button\" class=\"table-action\" data-bs-dismiss=\"modal\">Cancel</button>";
    private static final String CONFIRM_BUTTON =
            "<button type=\"submit\" class=\"btn-accent-sm clients-btn-danger\">Yes, delete</button>";

    private static void assertStyledDeleteButtons(String html) {
        assertTrue(html.contains(CANCEL_BUTTON), "Cancel is the outline button: " + html);
        assertTrue(html.contains(CONFIRM_BUTTON), "Yes, delete is the red danger button: " + html);
        // the classes are only styled when table-card-styles is on the page; without it they are plain buttons
        assertTrue(html.contains(".table-action{"), "table-card-styles must be loaded");
        assertTrue(html.contains(".btn-accent-sm{"), "table-card-styles must be loaded");
    }

    @Test
    void theDetailsPageDeleteModalButtonsAreStyled() throws Exception {
        assertStyledDeleteButtons(details(nami(false), new ClientDeleteSummary("nami san", false, 0, 0, 0, 0, 0, 0)));
    }

    @Test
    void theListDeleteModalButtonsAreStyled() throws Exception {
        when(clientService.getActiveClients()).thenReturn(List.of());
        when(repairService.getRepairRecordsGroupedByClient()).thenReturn(Map.of());
        when(clientService.deleteSummaries(any(), any())).thenReturn(Map.of());

        assertStyledDeleteButtons(render(get("/client")));
    }

    // ---- An archived client ---------------------------------------------------------------------------

    @Test
    void anArchivedClientShowsTheBannerRemovedFieldsAndNoActionButtons() throws Exception {
        Client archived = archivedNami();
        RepairRecord kept = new RepairRecord();
        kept.setRepairId(5L);
        kept.setJobOrderNumber("JO-00005");
        kept.setClient(archived);
        kept.setDeviceType("Laptop");
        kept.setStatus(RepairStatus.COMPLETED);
        kept.setCost(2500);
        when(repairService.getRepairRecordsByClient(12L)).thenReturn(List.of(kept));

        String html = details(archived, null);
        String text = readable(html);

        assertTrue(text.contains("Archived customer"), text);
        assertTrue(text.contains("Removed on Nov 3, 2026"), text);
        assertTrue(text.contains("nami san"), text);
        // contact number, email, address and the photo all read Removed
        assertTrue(text.split("Removed", -1).length - 1 >= 4, text);
        assertFalse(text.contains("No photo yet"), text);
        assertFalse(html.contains("<img class=\"cd-photo\""), html);
        // the kept sale is still listed
        assertTrue(text.contains("JO-00005"), text);
        assertTrue(text.contains("Php 2,500.00"), text);
        // read-only: no Edit, Add repair or Delete
        assertFalse(html.contains("href=\"/client/edit/12\""), html);
        assertFalse(html.contains("href=\"/repair/create?clientId=12\""), html);
        assertFalse(html.contains("cdDeleteModal"), html);
        assertFalse(text.contains("Delete customer"), text);
        assertTrue(html.contains("href=\"/repair?clientId=12\""), "View repairs stays");
        assertNoNullWord(html);
    }

    // ---- The Customers list ---------------------------------------------------------------------------

    @Test
    void theListCarriesTheDeleteMessagesAndShowsTheResultOfARemoval() throws Exception {
        Client active = nami(true);
        when(clientService.getActiveClients()).thenReturn(List.of(active));
        when(repairService.getRepairRecordsGroupedByClient()).thenReturn(Map.of());
        when(clientService.deleteSummaries(any(), any())).thenReturn(Map.of(12L,
                new ClientDeleteSummary("nami san", true, 5, 3, 0, 3, 2, 0)));

        String html = render(get("/client")
                .flashAttr("removedMessage", "robin was removed. 8 sale records were kept.")
                .flashAttr("removeError", "luffy could not be removed, so nothing was deleted. Please try again."));

        assertTrue(html.contains("var DELETE_INFO ="), html);
        assertTrue(html.contains("5 job orders and 3 orders are sales and will be kept under the name nami san."), html);
        assertTrue(html.contains("robin was removed. 8 sale records were kept."), html);
        assertTrue(html.contains("luffy could not be removed, so nothing was deleted. Please try again."), html);
        assertTrue(html.contains("id=\"clientsDeleteNote\""), html);
    }

    @Test
    void theListShowsNoResultBannerWhenNothingWasRemoved() throws Exception {
        when(clientService.getActiveClients()).thenReturn(List.of());
        when(repairService.getRepairRecordsGroupedByClient()).thenReturn(Map.of());
        when(clientService.deleteSummaries(any(), any())).thenReturn(Map.of());

        String html = render(get("/client"));

        assertFalse(html.contains("clients-flash-ok\" role"), html);
        assertFalse(html.contains("clients-flash-error\" role"), html);
    }
}
