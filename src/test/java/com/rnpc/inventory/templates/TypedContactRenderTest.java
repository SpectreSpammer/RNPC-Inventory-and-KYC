package com.rnpc.inventory.templates;

import com.rnpc.inventory.config.GlobalNavAttributes;
import com.rnpc.inventory.controller.AdminDashboardController;
import com.rnpc.inventory.controller.AppointmentController;
import com.rnpc.inventory.controller.OrderController;
import com.rnpc.inventory.dto.CalendarDay;
import com.rnpc.inventory.entity.Appointment;
import com.rnpc.inventory.entity.Client;
import com.rnpc.inventory.entity.Order;
import com.rnpc.inventory.entity.TypedContact;
import com.rnpc.inventory.entity.User;
import com.rnpc.inventory.service.AdminDashboardService;
import com.rnpc.inventory.service.AppointmentService;
import com.rnpc.inventory.service.CasePartsService;
import com.rnpc.inventory.service.CellphonePartsService;
import com.rnpc.inventory.service.ClientService;
import com.rnpc.inventory.service.CoolerPartsService;
import com.rnpc.inventory.service.CpuPartsService;
import com.rnpc.inventory.service.GpuPartsService;
import com.rnpc.inventory.service.LaptopPartsService;
import com.rnpc.inventory.service.MotherboardPartsService;
import com.rnpc.inventory.service.NotificationService;
import com.rnpc.inventory.service.OrderService;
import com.rnpc.inventory.service.ProfilePhotoService;
import com.rnpc.inventory.service.PsuPartsService;
import com.rnpc.inventory.service.RamPartsService;
import com.rnpc.inventory.service.RepairRecordService;
import com.rnpc.inventory.service.StoragePartsService;
import com.rnpc.inventory.service.UserService;
import com.rnpc.inventory.util.RecordAccess;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.thymeleaf.spring6.SpringTemplateEngine;
import org.thymeleaf.spring6.view.ThymeleafViewResolver;
import org.thymeleaf.templatemode.TemplateMode;
import org.thymeleaf.templateresolver.ClassLoaderTemplateResolver;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.Date;
import java.util.List;
import java.util.Optional;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

/**
 * Every page that names the person on an order or appointment, rendered with the real controllers
 * and templates over mocked services. A booking filed under a record with different details shows
 * only what was typed; the record's name appears for an admin and nobody else.
 */
class TypedContactRenderTest {

    private static final String OWNER = "owner@example.com";
    private static final String[] RECORD_DETAILS = {
            "Nami Record", "0999 000 0000", "record@example.com", "1 Record Street"};

    private final OrderService orders = mock(OrderService.class);
    private final AppointmentService appointments = mock(AppointmentService.class);
    private final UserService users = mock(UserService.class);
    private final NotificationService notifications = mock(NotificationService.class);

    private MockMvc mvc;
    private Order order;
    private Appointment appointment;

    private final Authentication admin = token("admin@example.com", "ROLE_ADMIN");
    private final Authentication owner = token(OWNER, "ROLE_CUSTOMER");

    private static Authentication token(String name, String role) {
        return new UsernamePasswordAuthenticationToken(name, "x", List.of(new SimpleGrantedAuthority(role)));
    }

    @BeforeEach
    void setUp() {
        User account = new User();
        account.setUsername(OWNER);
        account.setFullName("Account Holder");
        when(users.findByUsername(OWNER)).thenReturn(Optional.of(account));

        Client record = new Client();
        record.setClientId(12L);
        record.setFullName("Nami Record");
        record.setContactNumber("0999 000 0000");
        record.setEmail("record@example.com");
        record.setAddress("1 Record Street");
        record.setUser(account);

        order = new Order();
        order.setOrderId(40L);
        order.setOrderNumber("ORD-00040");
        order.setClient(record);
        order.setStatus(Order.OrderStatus.AWAITING_PAYMENT);
        order.setPaymentMethod(Order.PaymentMethod.GCASH);
        order.setCreatedAt(new Date());
        order.setTypedContact(TypedContact.of("Juan Typed", "09171112222", "juan@example.com", "2 Typed Road"));
        when(orders.getOrderById(40L)).thenReturn(order);
        when(orders.getAllOrders()).thenReturn(List.of(order));

        appointment = new Appointment();
        appointment.setAppointmentId(50L);
        appointment.setClient(record);
        appointment.setDeviceType("Laptop");
        appointment.setServiceType(Appointment.ServiceType.LAPTOP_REPAIR);
        appointment.setIssueDescription("No display");
        appointment.setPreferredDate(LocalDate.now().plusDays(3));
        appointment.setPreferredTime(LocalTime.of(10, 0));
        appointment.setCreatedAt(new Date());
        appointment.setTypedContact(TypedContact.of("Juan Typed", "09171112222", "juan@example.com", "2 Typed Road"));
        when(appointments.getAppointmentById(50L)).thenReturn(appointment);
        when(appointments.getAllAppointments()).thenReturn(List.of(appointment));
        List<CalendarDay> week = IntStream.range(0, 7)
                .mapToObj(i -> new CalendarDay(LocalDate.now().plusDays(i), true, i == 0,
                        i == 3 ? List.of(appointment) : List.<Appointment>of()))
                .toList();
        when(appointments.getMonthGrid(anyInt(), anyInt())).thenReturn(week);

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

        AdminDashboardService dashboard = new AdminDashboardService(orders, appointments,
                mock(RepairRecordService.class), mock(CpuPartsService.class), mock(GpuPartsService.class),
                mock(MotherboardPartsService.class), mock(RamPartsService.class),
                mock(StoragePartsService.class), mock(PsuPartsService.class), mock(CasePartsService.class),
                mock(CoolerPartsService.class), mock(LaptopPartsService.class), mock(CellphonePartsService.class));
        mvc = MockMvcBuilders.standaloneSetup(
                        new OrderController(orders, mock(ClientService.class), users, notifications, org.mockito.Mockito.mock(com.rnpc.inventory.service.BuildDraftService.class)),
                        new AppointmentController(mock(ClientService.class), appointments,
                                mock(RepairRecordService.class), users, notifications),
                        new AdminDashboardController(dashboard, notifications, users))
                .setControllerAdvice(new GlobalNavAttributes(users, mock(ProfilePhotoService.class)))
                .setViewResolvers(views).build();
    }

    private String render(MockHttpServletRequestBuilder request) throws Exception {
        var response = mvc.perform(request).andReturn().getResponse();
        assertEquals(200, response.getStatus());
        return response.getContentAsString();
    }

    private static void showsNothingFromTheRecord(String html) {
        for (String detail : RECORD_DETAILS) {
            assertFalse(html.contains(detail), "shows the record's " + detail);
        }
    }

    // ---- The person who booked, and the record's owner -----------------------------------------------

    @Test
    void theOrderPagesShowOnlyWhatWasTyped() throws Exception {
        MockHttpSession guest = new MockHttpSession();
        RecordAccess.rememberPlacedOrder(guest, 40L);

        for (String html : new String[]{
                render(get("/order/40").session(guest)),
                render(get("/order/40").principal(owner)),
                render(get("/order/40/modal").principal(owner))}) {
            assertTrue(html.contains("Juan Typed"), html);
            assertTrue(html.contains("0917 111 2222"), html);
            assertTrue(html.contains("2 Typed Road"), html);
            showsNothingFromTheRecord(html);
            assertFalse(html.contains("Customer record"), html);
        }
    }

    @Test
    void theAppointmentPagesShowOnlyWhatWasTyped() throws Exception {
        MockHttpSession guest = new MockHttpSession();
        RecordAccess.rememberPlacedAppointment(guest, 50L);

        for (String html : new String[]{
                render(get("/appointment/50").session(guest)),
                render(get("/appointment/50").principal(owner)),
                render(get("/appointment/50/modal").principal(owner))}) {
            assertTrue(html.contains("Juan Typed"), html);
            assertTrue(html.contains("0917 111 2222"), html);
            assertTrue(html.contains("juan@example.com"), html);
            showsNothingFromTheRecord(html);
            assertFalse(html.contains("Customer record"), html);
        }
    }

    @Test
    void anOrderWithNoAddressTypedShowsNoneRatherThanTheRecords() throws Exception {
        order.setTypedContact(TypedContact.of("Juan Typed", "09171112222", "juan@example.com", null));

        showsNothingFromTheRecord(render(get("/order/40").principal(owner)));
    }

    @Test
    void olderBookingsStillShowTheRecordsDetails() throws Exception {
        order.setTypedContact(null);
        appointment.setTypedContact(null);

        String orderPage = render(get("/order/40").principal(owner));
        assertTrue(orderPage.contains("Nami Record"), orderPage);
        assertTrue(orderPage.contains("1 Record Street"), orderPage);
        String appointmentPage = render(get("/appointment/50").principal(owner));
        assertTrue(appointmentPage.contains("Nami Record"), appointmentPage);
        assertTrue(appointmentPage.contains("record@example.com"), appointmentPage);
    }

    // ---- The admin -------------------------------------------------------------------------------------

    @Test
    void theAdminsOrderAndAppointmentViewsNameTheRecordToo() throws Exception {
        String orderPopup = render(get("/order/40/modal").principal(admin));
        assertTrue(orderPopup.contains("Juan Typed"), orderPopup);
        assertTrue(orderPopup.contains("2 Typed Road"), orderPopup);
        assertTrue(orderPopup.contains("Customer record: Nami Record"), orderPopup);

        String appointmentPopup = render(get("/appointment/50/modal").principal(admin));
        assertTrue(appointmentPopup.contains("Juan Typed"), appointmentPopup);
        assertTrue(appointmentPopup.contains("<dt>Customer record</dt><dd>Nami Record</dd>"), appointmentPopup);
    }

    @Test
    void theAdminListsCalendarAndDashboardShowTheTypedNameAndTheRecords() throws Exception {
        for (String url : new String[]{"/order", "/appointment", "/admin/dashboard"}) {
            String html = render(get(url).principal(admin));
            assertTrue(html.contains("Juan Typed"), url);
            assertTrue(html.contains("Customer record: Nami Record"), url);
        }
        String calendar = render(get("/appointment/calendar").principal(admin));
        assertTrue(calendar.contains("10:00 AM Juan Typed") || calendar.contains("10:00 am Juan Typed"), calendar);
        assertTrue(calendar.contains("title=\"Customer record: Nami Record\""), calendar);
    }

    @Test
    void aMatchingNameAddsNoRecordLine() throws Exception {
        order.setTypedContact(TypedContact.of("nami record", "09171112222", null, null));
        appointment.setTypedContact(TypedContact.of("nami record", "09171112222", null, null));

        for (String url : new String[]{"/order", "/appointment", "/appointment/calendar", "/admin/dashboard"}) {
            assertFalse(render(get(url).principal(admin)).contains("Customer record:"), url);
        }
    }
}
