package com.rnpc.inventory.controller;

import com.rnpc.inventory.entity.Appointment;
import com.rnpc.inventory.entity.Client;
import com.rnpc.inventory.entity.Order;
import com.rnpc.inventory.entity.RepairRecord;
import com.rnpc.inventory.entity.User;
import com.rnpc.inventory.repository.AppointmentRepository;
import com.rnpc.inventory.repository.ClientRepository;
import com.rnpc.inventory.repository.OrderRepository;
import com.rnpc.inventory.repository.RepairRecordRepository;
import com.rnpc.inventory.service.AppointmentService;
import com.rnpc.inventory.service.ClientService;
import com.rnpc.inventory.service.NotificationService;
import com.rnpc.inventory.service.OrderService;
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
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.validation.beanvalidation.LocalValidatorFactoryBean;
import org.springframework.web.servlet.view.InternalResourceViewResolver;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Date;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/**
 * Which client record a booking, checkout or walk-in ticket is filed under, and whether it gets an
 * owner. Real controllers and a real ClientService over an in-memory list standing in for the client table.
 */
class BookingLinkTest {

    private final List<Client> table = new ArrayList<>();
    private final ClientRepository repo = mock(ClientRepository.class);
    private final AppointmentRepository appointments = mock(AppointmentRepository.class);
    private final OrderService orders = mock(OrderService.class);
    private final RepairRecordService repairs = mock(RepairRecordService.class);
    private final UserService users = mock(UserService.class);
    private final User juan = user(5L, "juan@example.com");

    private MockMvc mvc;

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
        when(users.findByUsername("juan@example.com")).thenReturn(Optional.of(juan));
        when(users.findByUsername("admin@example.com")).thenReturn(Optional.of(user(1L, "admin@example.com")));
        when(appointments.save(any())).thenAnswer(call -> {
            Appointment a = call.getArgument(0);
            a.setAppointmentId(50L);
            return a;
        });
        when(orders.createOrder(any(), any(), any(), any(), any(), any(), any())).thenAnswer(call -> {
            Order order = new Order();
            order.setOrderId(40L);
            order.setOrderNumber("ORD-00040");
            order.setClient(call.getArgument(0));
            order.setTypedContact(call.getArgument(1));
            return order;
        });

        ClientService clients = new ClientService(repo, mock(RepairRecordRepository.class),
                mock(OrderRepository.class), mock(AppointmentRepository.class));
        LocalValidatorFactoryBean validator = new LocalValidatorFactoryBean();
        validator.afterPropertiesSet();
        NotificationService notifications = mock(NotificationService.class);
        when(repairs.createFromTicket(any(), any(), any())).thenReturn(new RepairRecord());
        mvc = MockMvcBuilders.standaloneSetup(
                        new OrderController(orders, clients, users, notifications, org.mockito.Mockito.mock(com.rnpc.inventory.service.BuildDraftService.class)),
                        new AppointmentController(clients,
                                new AppointmentService(appointments, mock(RepairRecordService.class)),
                                mock(RepairRecordService.class), users, notifications),
                        new TicketController(clients, repairs, notifications, users))
                .setValidator(validator)
                .setViewResolvers(new InternalResourceViewResolver("/views/", ".html")).build();
    }

    private static User user(long id, String username) {
        User u = new User();
        u.setId(id);
        u.setUsername(username);
        return u;
    }

    private static Authentication signedIn(String username, String role) {
        return new UsernamePasswordAuthenticationToken(username, "n/a", List.of(new SimpleGrantedAuthority(role)));
    }

    private static final Authentication JUAN = signedIn("juan@example.com", "ROLE_CUSTOMER");
    private static final Authentication ADMIN = signedIn("admin@example.com", "ROLE_ADMIN");

    private Client stored(long id, String number, User owner) {
        Client c = new Client();
        c.setClientId(id);
        c.setFullName("Record " + id);
        c.setContactNumber(number);
        c.setUser(owner);
        table.add(c);
        return c;
    }

    private Client bookAs(Authentication who, String number) throws Exception {
        MockHttpServletRequestBuilder request = post("/appointment/create")
                .param("fullName", "Juan Typed")
                .param("contactNumber", number)
                .param("email", "juan@example.com")
                .param("address", "2 Typed Road")
                .param("deviceType", "Laptop")
                .param("serviceType", "LAPTOP_REPAIR")
                .param("deviceCategory", "REGULAR_LAPTOP")
                .param("preferredDate", LocalDate.now().plusDays(3).toString())
                .param("preferredTime", "10:00")
                .param("issueDescription", "No display")
                .param("paymentMethod", "GCASH")
                .param("referenceNumber", "REF-2");
        mvc.perform(who == null ? request : request.principal(who));
        ArgumentCaptor<Appointment> saved = ArgumentCaptor.forClass(Appointment.class);
        verify(appointments, atLeastOnce()).save(saved.capture());
        return saved.getValue().getClient();
    }

    private Client checkoutAs(Authentication who, String number) throws Exception {
        MockHttpServletRequestBuilder request = post("/order/place")
                .param("cpuId", "1")
                .param("fullName", "Juan Typed")
                .param("contactNumber", number)
                .param("email", "juan@example.com")
                .param("address", "2 Typed Road")
                .param("paymentMethod", "GCASH")
                .param("fulfilmentMethod", "DELIVERY")
                .param("referenceNumber", "REF-1");
        mvc.perform(who == null ? request : request.principal(who));
        ArgumentCaptor<Client> used = ArgumentCaptor.forClass(Client.class);
        verify(orders, atLeastOnce()).createOrder(used.capture(), any(), any(), any(), any(), any(), any());
        return used.getValue();
    }

    // ---- Signed in ---------------------------------------------------------------------------------

    @Test
    void aSignedInBookingNeverClaimsAnExistingRecord() throws Exception {
        Client walkIn = stored(12, "0917 111 2222", null);

        Client used = bookAs(JUAN, "09171112222");

        assertNotSame(walkIn, used);
        assertSame(juan, used.getUser());
        assertNull(walkIn.getUser(), "the existing record stays unlinked");
        assertEquals("Record 12", walkIn.getFullName());
        assertEquals(2, table.size());
    }

    @Test
    void aSignedInCheckoutNeverClaimsAnExistingRecord() throws Exception {
        Client walkIn = stored(12, "0917 111 2222", null);

        Client used = checkoutAs(JUAN, "09171112222");

        assertNotSame(walkIn, used);
        assertSame(juan, used.getUser());
        assertNull(walkIn.getUser());
    }

    @Test
    void theNewLinkRecordsWhenAndHow() throws Exception {
        Date before = new Date();

        Client booked = bookAs(JUAN, "09171112222");
        assertEquals("Customer, at booking", booked.getLinkedBy());
        assertNotNull(booked.getLinkedAt());
        assertNotNull(booked.getCreatedAt());
        assertEquals(false, booked.getLinkedAt().before(before));

        table.clear();
        assertEquals("Customer, at checkout", checkoutAs(JUAN, "09171112222").getLinkedBy());
    }

    @Test
    void theAccountsOwnRecordWinsOverAnotherRecordWithTheTypedNumber() throws Exception {
        Client stranger = stored(12, "0917 999 0000", null);
        Client own = stored(20, "0917 111 2222", juan);

        assertSame(own, bookAs(JUAN, "09179990000"));
        assertSame(own, checkoutAs(JUAN, "09179990000"));
        assertNull(stranger.getUser());
        assertEquals("0917 111 2222", own.getContactNumber(), "the record is not rewritten");
        assertEquals(2, table.size());
    }

    @Test
    void anAccountWithSeveralRecordsUsesTheOneWithTheTypedNumber() throws Exception {
        Client first = stored(20, "0917 111 2222", juan);
        Client second = stored(21, "0917 333 4444", juan);

        assertSame(second, bookAs(JUAN, "09173334444"));
        assertSame(first, bookAs(JUAN, "09175556666"), "no number match: the oldest of their own");
    }

    @Test
    void anArchivedOwnRecordIsNotReused() throws Exception {
        Client removed = stored(20, "0917 111 2222", juan);
        removed.setArchivedAt(new Date());

        Client used = bookAs(JUAN, "09171112222");

        assertNotSame(removed, used);
        assertSame(juan, used.getUser());
    }

    // ---- Signed out --------------------------------------------------------------------------------

    @Test
    void aSignedOutBookingNeverAttachesToALinkedRecord() throws Exception {
        Client owned = stored(12, "0917 111 2222", juan);

        Client used = bookAs(null, "09171112222");

        assertNotSame(owned, used);
        assertNull(used.getUser());
        assertSame(used, checkoutAs(null, "09171112222"), "the unlinked record is reused");
        assertEquals(2, table.size());
    }

    @Test
    void aRecordAGuestCreatesSaysHowItCameToExist() throws Exception {
        Client booked = bookAs(null, "09171112222");
        assertEquals("Guest, at booking", booked.getLinkedBy());
        assertNotNull(booked.getLinkedAt());
        assertNull(booked.getUser());

        Client bought = checkoutAs(null, "09175556666");
        assertEquals("Guest, at checkout", bought.getLinkedBy());
        assertNotNull(bought.getLinkedAt());
    }

    @Test
    void aSignedOutBookingReusesAnUnlinkedRecordPastAnOlderLinkedOne() throws Exception {
        stored(12, "0917 111 2222", juan);
        Client walkIn = stored(13, "0917 111 2222", null);

        assertSame(walkIn, bookAs(null, "09171112222"));
        assertEquals(2, table.size());
    }

    // ---- Staff: walk-in tickets and admin bookings -------------------------------------------------

    private Client walkIn(String number) throws Exception {
        mvc.perform(post("/ticket/create")
                .param("fullName", "Juan Typed")
                .param("contactNumber", number)
                .param("email", "juan@example.com")
                .param("deviceType", "Laptop")
                .param("modelName", "Aspire 5")
                .param("issueDescription", "No display")
                .principal(ADMIN));
        ArgumentCaptor<Client> used = ArgumentCaptor.forClass(Client.class);
        verify(repairs, atLeastOnce()).createFromTicket(used.capture(), any(), any());
        return used.getValue();
    }

    private void assertEnteredByStaff(Client created, String origin) {
        assertNull(created.getUser());
        assertNotNull(created.getLinkedAt());
        assertEquals("Staff admin@example.com-1, " + origin, created.getLinkedBy());
    }

    @Test
    void aWalkInTicketNeverAttachesToALinkedRecord() throws Exception {
        Client owned = stored(12, "0917 111 2222", juan);

        Client used = walkIn("09171112222");

        assertNotSame(owned, used);
        assertEnteredByStaff(used, "walk-in ticket");
        assertNull(owned.getEmail(), "the linked record is not filled in either");
        assertSame(used, walkIn("09171112222"), "the next walk-in reuses the unlinked record");
        assertEquals(2, table.size());
    }

    @Test
    void aWalkInTicketReusesAnUnlinkedRecordPastAnOlderLinkedOne() throws Exception {
        stored(12, "0917 111 2222", juan);
        Client unlinked = stored(13, "0917 111 2222", null);

        assertSame(unlinked, walkIn("09171112222"));
        assertEquals("juan@example.com", unlinked.getEmail(), "blank details are filled in");
        assertNull(unlinked.getLinkedBy(), "a reused record is not restamped");
        assertEquals(2, table.size());
    }

    @Test
    void anAdminBookingNeverAttachesToALinkedRecord() throws Exception {
        Client owned = stored(12, "0917 111 2222", juan);

        Client booked = bookAs(ADMIN, "09171112222");

        assertNotSame(owned, booked);
        assertEnteredByStaff(booked, "admin booking");
        assertSame(booked, checkoutAs(ADMIN, "09171112222"));
        assertSame(juan, owned.getUser());
        assertEquals(2, table.size());
    }

    @Test
    void anAdminCheckoutStampsTheRecordItCreates() throws Exception {
        assertEnteredByStaff(checkoutAs(ADMIN, "09175556666"), "admin checkout");
    }

    @Test
    void anAdminBookingReusesAnUnlinkedRecordAndLinksNothing() throws Exception {
        Client unlinked = stored(12, "0917 111 2222", null);

        assertSame(unlinked, bookAs(ADMIN, "09171112222"));
        assertNull(unlinked.getUser());
        assertNull(unlinked.getLinkedBy());
        assertEquals(1, table.size());
    }
}
