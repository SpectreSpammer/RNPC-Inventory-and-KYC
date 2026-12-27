package com.rnpc.inventory.controller;

import com.rnpc.inventory.entity.Appointment;
import com.rnpc.inventory.entity.Client;
import com.rnpc.inventory.entity.RepairRecord;
import com.rnpc.inventory.entity.User;
import com.rnpc.inventory.repository.AppointmentRepository;
import com.rnpc.inventory.repository.ClientRepository;
import com.rnpc.inventory.repository.OrderRepository;
import com.rnpc.inventory.repository.RepairRecordRepository;
import com.rnpc.inventory.service.AppointmentService;
import com.rnpc.inventory.service.ClientService;
import com.rnpc.inventory.service.NotificationService;
import com.rnpc.inventory.service.RepairRecordService;
import com.rnpc.inventory.service.UserService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.domain.Sort;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.validation.BindingResult;
import org.springframework.validation.beanvalidation.LocalValidatorFactoryBean;
import org.springframework.web.servlet.view.InternalResourceViewResolver;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/**
 * The account tick box on the walk-in ticket and admin booking forms (linkUserId): where the job is
 * filed with it, without it, and when somebody who is not an admin posts it. Real controllers and a
 * real ClientService over an in-memory list standing in for the client table.
 */
class CounterLinkTest {

    private static final String NUMBER = "09171112222";

    private final List<Client> table = new ArrayList<>();
    private final List<User> accounts = new ArrayList<>();
    private final ClientRepository repo = mock(ClientRepository.class);
    private final AppointmentRepository appointments = mock(AppointmentRepository.class);
    private final RepairRecordService repairs = mock(RepairRecordService.class);
    private final UserService users = mock(UserService.class);
    private final User nami = account(5L, "nami@example.com", "0917 111 2222");
    private final User juan = account(6L, "juan@example.com", null);

    private MockMvc mvc;

    private static final Authentication ADMIN = signedIn("admin@example.com", "ROLE_ADMIN");
    private static final Authentication JUAN = signedIn("juan@example.com", "ROLE_CUSTOMER");

    @BeforeEach
    void setUp() {
        when(repo.findAll(any(Sort.class))).thenAnswer(call -> table.stream()
                .sorted(Comparator.comparing(Client::getClientId)).toList());
        when(repo.save(any(Client.class))).thenAnswer(call -> {
            Client c = call.getArgument(0);
            if (c.getClientId() == null) {
                c.setClientId(100L + table.size());
                table.add(c);
            }
            return c;
        });
        User admin = account(1L, "admin@example.com", null);
        admin.setRole(User.Role.ADMIN);
        accounts.remove(admin);
        when(users.findAll()).thenReturn(accounts);
        when(users.findByUsername("admin@example.com")).thenReturn(Optional.of(admin));
        when(users.findByUsername("juan@example.com")).thenReturn(Optional.of(juan));
        when(appointments.save(any())).thenAnswer(call -> {
            Appointment a = call.getArgument(0);
            a.setAppointmentId(50L);
            return a;
        });
        when(repairs.createFromTicket(any(), any(), any())).thenReturn(new RepairRecord());

        ClientService clients = new ClientService(repo, mock(RepairRecordRepository.class),
                mock(OrderRepository.class), mock(AppointmentRepository.class));
        LocalValidatorFactoryBean validator = new LocalValidatorFactoryBean();
        validator.afterPropertiesSet();
        NotificationService notifications = mock(NotificationService.class);
        mvc = MockMvcBuilders.standaloneSetup(
                        new AppointmentController(clients,
                                new AppointmentService(appointments, mock(RepairRecordService.class)),
                                mock(RepairRecordService.class), users, notifications),
                        new TicketController(clients, repairs, notifications, users))
                .setValidator(validator)
                .setViewResolvers(new InternalResourceViewResolver("/views/", ".html")).build();
    }

    private User account(long id, String username, String number) {
        User u = new User();
        u.setId(id);
        u.setUsername(username);
        u.setEmail(username);
        u.setRole(User.Role.CUSTOMER);
        u.setContactNumber(number);
        accounts.add(u);
        return u;
    }

    private static Authentication signedIn(String username, String role) {
        return new UsernamePasswordAuthenticationToken(username, "n/a", List.of(new SimpleGrantedAuthority(role)));
    }

    private Client stored(long id, String number, User owner) {
        Client c = new Client();
        c.setClientId(id);
        c.setFullName("Record " + id);
        c.setContactNumber(number);
        c.setUser(owner);
        table.add(c);
        return c;
    }

    private MvcResult ticket(String number, Long linkUserId) throws Exception {
        MockHttpServletRequestBuilder request = post("/ticket/create")
                .param("fullName", "Nami Typed")
                .param("contactNumber", number)
                .param("deviceType", "Laptop")
                .param("modelName", "Aspire 5")
                .param("issueDescription", "No display")
                .principal(ADMIN);
        if (linkUserId != null) {
            request.param("linkUserId", String.valueOf(linkUserId));
        }
        return mvc.perform(request).andReturn();
    }

    private Client walkIn(String number, Long linkUserId) throws Exception {
        ticket(number, linkUserId);
        ArgumentCaptor<Client> used = ArgumentCaptor.forClass(Client.class);
        verify(repairs, atLeastOnce()).createFromTicket(used.capture(), any(), any());
        return used.getValue();
    }

    private MvcResult booking(Authentication who, String number, Long linkUserId) throws Exception {
        MockHttpServletRequestBuilder request = post("/appointment/create")
                .param("fullName", "Nami Typed")
                .param("contactNumber", number)
                .param("email", "typed@example.com")
                .param("address", "2 Typed Road")
                .param("deviceType", "Laptop")
                .param("serviceType", "LAPTOP_REPAIR")
                .param("deviceCategory", "REGULAR_LAPTOP")
                .param("preferredDate", LocalDate.now().plusDays(3).toString())
                .param("preferredTime", "10:00")
                .param("issueDescription", "No display")
                .param("paymentMethod", "GCASH")
                .param("referenceNumber", "REF-2");
        if (linkUserId != null) {
            request.param("linkUserId", String.valueOf(linkUserId));
        }
        return mvc.perform(who == null ? request : request.principal(who)).andReturn();
    }

    private Client booked(Authentication who, String number, Long linkUserId) throws Exception {
        booking(who, number, linkUserId);
        ArgumentCaptor<Appointment> saved = ArgumentCaptor.forClass(Appointment.class);
        verify(appointments, atLeastOnce()).save(saved.capture());
        return saved.getValue().getClient();
    }

    // ---- Ticked ------------------------------------------------------------------------------------

    @Test
    void aTickedTicketGoesOnTheAccountsOwnRecordWithTheNumber() throws Exception {
        stored(12, "0917 111 2222", null);
        Client own = stored(20, "0917 111 2222", nami);

        assertSame(own, walkIn(NUMBER, 5L));
        assertNull(own.getLinkedBy(), "a reused record is not restamped");
        assertEquals(2, table.size(), "no linked duplicate");
    }

    @Test
    void otherwiseATickedTicketGetsANewLinkedRecordAndTheUnlinkedOneStaysPrivate() throws Exception {
        Client earlier = stored(12, "0917 111 2222", null);

        Client used = walkIn(NUMBER, 5L);

        assertNotSame(earlier, used);
        assertSame(nami, used.getUser());
        assertNotNull(used.getLinkedAt());
        assertEquals("Staff admin@example.com-1, linked at the counter, walk-in ticket", used.getLinkedBy());
        assertNull(earlier.getUser(), "its earlier history is not shared");
        assertEquals(2, table.size());
    }

    @Test
    void anAdminBookingFollowsTheSameRule() throws Exception {
        Client used = booked(ADMIN, NUMBER, 5L);
        assertSame(nami, used.getUser());
        assertEquals("Staff admin@example.com-1, linked at the counter, admin booking", used.getLinkedBy());

        assertSame(used, booked(ADMIN, NUMBER, 5L), "the second booking goes on the same record");
        assertEquals(1, table.size());
    }

    // ---- Not ticked, the default -------------------------------------------------------------------

    @Test
    void withoutATickATicketIsUnlinkedEvenThoughAnAccountMatches() throws Exception {
        Client own = stored(20, "0917 111 2222", nami);

        Client used = walkIn(NUMBER, null);

        assertNotSame(own, used);
        assertNull(used.getUser());
        assertEquals("Staff admin@example.com-1, walk-in ticket", used.getLinkedBy());
        assertSame(used, walkIn(NUMBER, null), "and the unlinked record is reused, as before");
    }

    @Test
    void withoutATickAnAdminBookingIsUnlinked() throws Exception {
        Client used = booked(ADMIN, NUMBER, null);

        assertNull(used.getUser());
        assertEquals("Staff admin@example.com-1, admin booking", used.getLinkedBy());
    }

    // ---- Refused -----------------------------------------------------------------------------------

    @Test
    void aTickForAnAccountWithoutTheNumberSavesNothing() throws Exception {
        for (Long userId : List.of(6L, 1L, 999L)) {
            BindingResult errors = (BindingResult) ticket(NUMBER, userId).getModelAndView().getModel()
                    .get(BindingResult.MODEL_KEY_PREFIX + "ticketDto");
            assertTrue(errors.hasFieldErrors("contactNumber"), "account " + userId);
            assertEquals(userId, booking(ADMIN, NUMBER, userId).getModelAndView().getModel().get("linkUserId"));
        }

        assertTrue(table.isEmpty());
        verify(repairs, never()).createFromTicket(any(), any(), any());
        verify(appointments, never()).save(any());
    }

    @Test
    void aTickForAnAccountWithNoEmailSavesNothingOnEitherForm() throws Exception {
        nami.setEmail(null);

        BindingResult errors = (BindingResult) ticket(NUMBER, 5L).getModelAndView().getModel()
                .get(BindingResult.MODEL_KEY_PREFIX + "ticketDto");
        assertTrue(errors.hasFieldErrors("contactNumber"));
        booking(ADMIN, NUMBER, 5L);

        assertTrue(table.isEmpty());
        verify(repairs, never()).createFromTicket(any(), any(), any());
        verify(appointments, never()).save(any());
    }

    @Test
    void aCustomerOrGuestCannotLinkAnythingByPostingTheField() throws Exception {
        Client guest = booked(null, NUMBER, 5L);
        assertNull(guest.getUser());
        assertEquals("Guest, at booking", guest.getLinkedBy());

        // Signed in as someone else: the booking stays theirs, not the account they named.
        Client theirs = booked(JUAN, NUMBER, 5L);
        assertSame(juan, theirs.getUser());
        assertEquals("Customer, at booking", theirs.getLinkedBy());
    }
}
