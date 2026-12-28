package com.rnpc.inventory.templates;

import com.rnpc.inventory.controller.ClientController;
import com.rnpc.inventory.entity.Client;
import com.rnpc.inventory.entity.User;
import com.rnpc.inventory.repository.AppointmentRepository;
import com.rnpc.inventory.repository.ClientRepository;
import com.rnpc.inventory.repository.OrderRepository;
import com.rnpc.inventory.repository.RepairRecordRepository;
import com.rnpc.inventory.service.ClientService;
import com.rnpc.inventory.service.NotificationService;
import com.rnpc.inventory.service.RepairRecordService;
import com.rnpc.inventory.service.UserService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.Sort;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.thymeleaf.spring6.SpringTemplateEngine;
import org.thymeleaf.spring6.view.ThymeleafViewResolver;
import org.thymeleaf.templatemode.TemplateMode;
import org.thymeleaf.templateresolver.ClassLoaderTemplateResolver;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.Date;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.flash;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Staff Link and Unlink on the customer details page: the real controller, ClientService and page
 * over an in-memory list standing in for the client table. Who may reach the two routes is
 * ClientLinkSecurityTest. No Spring context, no database.
 */
class ClientLinkTest {

    private final List<Client> table = new ArrayList<>();
    private final List<User> accounts = new ArrayList<>();
    private final ClientRepository repo = mock(ClientRepository.class);
    private final UserService users = mock(UserService.class);
    private final Authentication admin = new UsernamePasswordAuthenticationToken(
            "admin@example.com", "n/a", List.of(new SimpleGrantedAuthority("ROLE_ADMIN")));
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        when(repo.findAll(any(Sort.class))).thenAnswer(call -> table.stream()
                .sorted(Comparator.comparing(Client::getClientId)).toList());
        when(repo.findById(any())).thenAnswer(call -> table.stream()
                .filter(c -> c.getClientId().equals(call.getArgument(0))).findFirst());
        when(repo.save(any(Client.class))).thenAnswer(call -> call.getArgument(0));
        when(users.findAll()).thenReturn(accounts);
        User staff = account(1, "Test Admin", "admin@example.com", "0917 111 2222");
        staff.setRole(User.Role.ADMIN);
        when(users.findByUsername("admin@example.com")).thenReturn(Optional.of(staff));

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

        ClientService clients = new ClientService(repo, mock(RepairRecordRepository.class),
                mock(OrderRepository.class), mock(AppointmentRepository.class));
        mvc = MockMvcBuilders.standaloneSetup(new ClientController(clients, mock(RepairRecordService.class),
                        mock(NotificationService.class), users))
                .setViewResolvers(views).build();
    }

    private User account(long id, String name, String email, String number) {
        User u = new User();
        u.setId(id);
        u.setFullName(name);
        u.setUsername(email);
        u.setEmail(email);
        u.setRole(User.Role.CUSTOMER);
        u.setContactNumber(number);
        accounts.add(u);
        return u;
    }

    private Client record(long id, String number, User owner) {
        Client c = new Client();
        c.setClientId(id);
        c.setFullName("Record " + id);
        c.setContactNumber(number);
        c.setUser(owner);
        table.add(c);
        return c;
    }

    private String page(long id) throws Exception {
        return mvc.perform(get("/client/view/" + id).principal(admin))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
    }

    private void assertNoLinkControls(String html) {
        assertFalse(html.contains("/client/link/"), html);
        assertFalse(html.contains("cdLinkModal"), html);
        assertFalse(html.contains("uses this contact number"), "no empty state either");
    }

    // ---- What the page offers ----------------------------------------------------------------------

    @Test
    void aMatchingAccountIsOfferedByNameWithWhatLinkingShares() throws Exception {
        record(12, "0917 111 2222", null);
        account(5, "Nami Navigator", "nami@example.com", "+63 917-111-2222");

        String html = page(12);

        assertTrue(html.contains("An account uses this contact number:"), html);
        assertTrue(html.contains("Link this record to Nami Navigator?"), html);
        assertTrue(html.contains("action=\"/client/link/12\""), html);
        String flat = html.replaceAll("\\s+", " ");
        assertTrue(flat.contains("will see this record's whole history, not just today's job: every repair, "
                + "order, appointment and receipt, and the contact details on them, including any a guest "
                + "booked with this phone number."), flat);
        assertFalse(html.contains("cdUnlinkModal"), html);
    }

    @Test
    void anAccountWhoseOwnRecordHasTheNumberMatchesEvenWithNothingOnItsProfile() throws Exception {
        record(12, "0917 111 2222", null);
        User booked = account(5, "Nami Navigator", "nami@example.com", null);
        record(20, "09171112222", booked);

        assertTrue(page(12).contains("Link this record to Nami Navigator?"));
    }

    @Test
    void severalMatchingAccountsAreAllListedForStaffToChoose() throws Exception {
        record(12, "0917 111 2222", null);
        account(5, "Nami", "nami@example.com", "09171112222");
        account(6, "Robin", "robin@example.com", "09171112222");

        String html = page(12);

        assertTrue(html.contains("More than one account uses this contact number. Choose the right one:"), html);
        assertTrue(html.contains("cdLinkModal-5") && html.contains("cdLinkModal-6"), html);
    }

    @Test
    void noButtonAppearsWhenNoCustomerAccountMatches() throws Exception {
        record(12, "0917 111 2222", null);
        account(5, "Nami", "nami@example.com", "09179999999");

        // The admin account in setUp has this number and is never offered.
        assertNoLinkControls(page(12));
    }

    // Nobody can sign in to an account with no email, so it is never offered - and the page says nothing.
    @Test
    void anAccountWithNoEmailIsNotOfferedAndCannotBeForced() throws Exception {
        Client walkIn = record(12, "0917 111 2222", null);
        account(5, "Legacy", null, "09171112222");
        account(6, "Blank", " ", "09171112222");

        assertNoLinkControls(page(12));
        assertEquals("[]", mvc.perform(post("/client/account-matches").param("number", "09171112222")
                .principal(admin)).andReturn().getResponse().getContentAsString());
        mvc.perform(post("/client/link/12").param("userId", "5").principal(admin))
                .andExpect(flash().attributeExists("linkError"));
        assertNull(walkIn.getUser());
        verify(repo, never()).save(any());
    }

    @Test
    void onlyTheAccountWithAnEmailIsOfferedWhenBothHoldTheNumber() throws Exception {
        record(12, "0917 111 2222", null);
        account(5, "Legacy", null, "09171112222");
        account(6, "Nami", "nami@example.com", "09171112222");

        String html = page(12);

        assertTrue(html.contains("An account uses this contact number:"), html);
        assertTrue(html.contains("cdLinkModal-6"), html);
        assertFalse(html.contains("cdLinkModal-5"), html);
    }

    @Test
    void aRecordAlreadyLinkedToAnAccountWithNoEmailKeepsItsUnlinkButton() throws Exception {
        User legacy = account(5, "Legacy Holder", null, "09171112222");
        Client c = record(12, "0917 111 2222", legacy);

        String html = page(12);

        assertTrue(html.contains("action=\"/client/unlink/12\""), html);
        assertTrue(html.contains("Unlink account"), html);
        assertNoLinkControls(html);
        assertEquals(legacy, c.getUser());
        verify(repo, never()).save(any());
    }

    // Every stamp sits under the one neutral heading, on a walk-in record too: before this, a walk-in
    // record's stamp was stored and never shown.
    @Test
    void aWalkInRecordShowsItsStampWhateverItRecords() throws Exception {
        Client c = record(12, "0917 111 2222", null);
        c.setLinkedAt(new java.text.SimpleDateFormat("yyyy-MM-dd").parse("2026-12-20"));
        for (String stamp : List.of("Guest, at booking", "Guest, at checkout", "Staff Test Admin-1, walk-in ticket",
                "Staff Test Admin-1, added by hand", "Staff Test Admin-1, unlinked by hand")) {
            c.setLinkedBy(stamp);

            String flat = page(12).replaceAll("\\s+", " ");

            assertTrue(flat.contains("<dt>Recorded</dt> <dd>Dec 20, 2026 - " + stamp + "</dd>"), flat);
            assertFalse(flat.contains("<dt>Account holder</dt>"), flat);
        }
    }

    @Test
    void aWalkInRecordWithNoStampHasNoRecordedRow() throws Exception {
        record(12, "0917 111 2222", null);

        String html = page(12);

        assertFalse(html.contains("<dt>Recorded</dt>"), html);
        assertFalse(html.contains("Date not recorded"), html);
    }

    @Test
    void aLinkedRecordWithNoStampSaysTheDateWasNotRecorded() throws Exception {
        record(12, "0917 111 2222", account(5, "Nami Navigator", "nami@example.com", "09171112222"));

        String flat = page(12).replaceAll("\\s+", " ");

        assertTrue(flat.contains("<dt>Recorded</dt> <dd>Date not recorded</dd>"), flat);
    }

    @Test
    void aLinkedRecordNamesItsAccountWhenAndByWhomAndOffersOnlyUnlink() throws Exception {
        Client c = record(12, "0917 111 2222", account(5, "Nami Navigator", "nami@example.com", "09171112222"));
        c.setLinkedAt(new java.text.SimpleDateFormat("yyyy-MM-dd").parse("2026-12-20"));
        c.setLinkedBy("Customer, at booking");

        String html = page(12);

        assertTrue(html.contains("Nami Navigator"), html);
        assertTrue(html.contains("Dec 20, 2026 - Customer, at booking"), html);
        assertTrue(html.contains("action=\"/client/unlink/12\""), html);
        assertTrue(html.replaceAll("\\s+", " ").contains("will stop seeing the repairs, orders, appointments "
                + "and receipts on this record."), html);
        assertNoLinkControls(html);
    }

    @Test
    void anArchivedRecordOffersNeither() throws Exception {
        Client c = record(12, "", account(5, "Nami", "nami@example.com", "09171112222"));
        c.setArchivedAt(new Date());

        String html = page(12);

        assertFalse(html.contains("cdUnlinkModal"), html);
        assertNoLinkControls(html);
    }

    // The lookup behind the walk-in and booking forms: the same matching as the Link button.
    @Test
    void theLookupNamesTheAccountsHoldingATypedNumber() throws Exception {
        account(5, "Nami Navigator", "nami@example.com", "09171112222");
        User booked = account(6, "Robin", "robin@example.com", null);
        record(20, "0917 111 2222", booked);
        account(7, "Other", "other@example.com", "09179999999");

        String json = mvc.perform(post("/client/account-matches").param("number", "+63 917-111-2222")
                        .principal(admin))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();

        assertTrue(json.contains("nami@example.com") && json.contains("Nami Navigator"), json);
        assertTrue(json.contains("robin@example.com"), json);
        assertFalse(json.contains("other@example.com") || json.contains("admin@example.com"), json);
        assertEquals("[]", mvc.perform(post("/client/account-matches").param("number", "").principal(admin))
                .andReturn().getResponse().getContentAsString());
    }

    // ---- Link --------------------------------------------------------------------------------------

    @Test
    void linkSetsTheAccountAndStampsWhoDidIt() throws Exception {
        Client walkIn = record(12, "0917 111 2222", null);
        User nami = account(5, "Nami", "nami@example.com", "09171112222");

        mvc.perform(post("/client/link/12").param("userId", "5").principal(admin))
                .andExpect(redirectedUrl("/client/view/12"))
                .andExpect(flash().attributeExists("linkMessage"));

        assertSame(nami, walkIn.getUser());
        assertNotNull(walkIn.getLinkedAt());
        assertEquals("Staff Test Admin-1, linked by hand", walkIn.getLinkedBy());
    }

    @Test
    void anAccountWhoseNumberDoesNotMatchCannotBeForced() throws Exception {
        Client walkIn = record(12, "0917 111 2222", null);
        account(5, "Stranger", "stranger@example.com", "09179999999");

        for (String userId : List.of("5", "1", "999")) {
            mvc.perform(post("/client/link/12").param("userId", userId).principal(admin))
                    .andExpect(flash().attributeExists("linkError"));
        }

        assertNull(walkIn.getUser());
        assertNull(walkIn.getLinkedBy());
        verify(repo, never()).save(any());
    }

    @Test
    void aRecordThatAlreadyHasAnAccountIsNotMovedToAnother() throws Exception {
        User owner = account(5, "Nami", "nami@example.com", "09171112222");
        account(6, "Robin", "robin@example.com", "09171112222");
        Client c = record(12, "0917 111 2222", owner);

        mvc.perform(post("/client/link/12").param("userId", "6").principal(admin))
                .andExpect(flash().attributeExists("linkError"));

        assertSame(owner, c.getUser());
    }

    // ---- Unlink ------------------------------------------------------------------------------------

    @Test
    void unlinkClearsTheAccountAndKeepsAStamp() throws Exception {
        Client c = record(12, "0917 111 2222", account(5, "Nami", "nami@example.com", "09171112222"));

        mvc.perform(post("/client/unlink/12").principal(admin))
                .andExpect(redirectedUrl("/client/view/12"))
                .andExpect(flash().attribute("linkMessage", "Unlinked from Nami. Nothing was deleted."));

        assertNull(c.getUser());
        assertNotNull(c.getLinkedAt());
        assertEquals("Staff Test Admin-1, unlinked by hand", c.getLinkedBy());
    }

    @Test
    void anArchivedOrUnknownRecordIsA404ForBoth() throws Exception {
        Client archived = record(12, "", account(5, "Nami", "nami@example.com", "09171112222"));
        archived.setArchivedAt(new Date());

        for (String path : List.of("/client/unlink/12", "/client/unlink/99")) {
            mvc.perform(post(path).principal(admin)).andExpect(status().isNotFound());
        }
        mvc.perform(post("/client/link/12").param("userId", "5").principal(admin)).andExpect(status().isNotFound());
        assertNotNull(archived.getUser());
    }
}
