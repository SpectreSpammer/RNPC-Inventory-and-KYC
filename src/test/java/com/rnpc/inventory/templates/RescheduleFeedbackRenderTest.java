package com.rnpc.inventory.templates;

import com.rnpc.inventory.config.GlobalNavAttributes;
import com.rnpc.inventory.controller.AppointmentController;
import com.rnpc.inventory.entity.Appointment;
import com.rnpc.inventory.entity.Client;
import com.rnpc.inventory.entity.Order;
import com.rnpc.inventory.entity.TypedContact;
import com.rnpc.inventory.entity.User;
import com.rnpc.inventory.service.AppointmentService;
import com.rnpc.inventory.service.ClientService;
import com.rnpc.inventory.service.NotificationService;
import com.rnpc.inventory.service.ProfilePhotoService;
import com.rnpc.inventory.service.RepairRecordService;
import com.rnpc.inventory.service.UserService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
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
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

/**
 * Appointments batch, step 3: the three reschedule modals (the admin list, the customer list and the admin
 * appointment page) rendered with the real controller and templates over a mocked service. Each date input
 * carries today as its {@code min}; the prefill is the stored slot while it is still ahead and blank once it
 * has passed; and both lists show the refusal message the reschedule route flashes.
 */
class RescheduleFeedbackRenderTest {

    private static final String OWNER = "owner@example.com";
    private static final String MESSAGE = "The appointment was not rescheduled. The new date has already passed. "
            + "Choose today or a later date.";

    private final AppointmentService appointments = mock(AppointmentService.class);
    private final UserService users = mock(UserService.class);

    private MockMvc mvc;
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

        Client client = new Client();
        client.setClientId(12L);
        client.setFullName("Nami Record");
        client.setContactNumber("0999 000 0000");
        client.setUser(account);

        appointment = new Appointment();
        appointment.setAppointmentId(50L);
        appointment.setClient(client);
        appointment.setDeviceType("Laptop");
        appointment.setServiceType(Appointment.ServiceType.LAPTOP_REPAIR);
        appointment.setIssueDescription("No display");
        appointment.setStatus(Appointment.Status.PENDING);
        appointment.setPaymentMethod(Order.PaymentMethod.GCASH);
        appointment.setReferenceNumber("REF-123");
        appointment.setRefundStatus(Appointment.RefundStatus.NOT_APPLICABLE);
        appointment.setPreferredDate(LocalDate.now().plusDays(10));
        appointment.setPreferredTime(LocalTime.of(14, 30));
        appointment.setCreatedAt(new Date());
        appointment.setTypedContact(TypedContact.of("Juan Typed", "09171112222", "juan@example.com", "2 Typed Road"));
        when(appointments.getAppointmentById(50L)).thenReturn(appointment);
        when(appointments.getAllAppointments()).thenReturn(List.of(appointment));
        when(appointments.getAppointmentsForUser(OWNER)).thenReturn(List.of(appointment));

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
                        new AppointmentController(mock(ClientService.class), appointments,
                                mock(RepairRecordService.class), users, mock(NotificationService.class)))
                .setControllerAdvice(new GlobalNavAttributes(users, mock(ProfilePhotoService.class)))
                .setViewResolvers(views).build();
    }

    private String render(MockHttpServletRequestBuilder request) throws Exception {
        var response = mvc.perform(request).andReturn().getResponse();
        assertEquals(200, response.getStatus());
        return response.getContentAsString();
    }

    /** The one {@code <input name="...">} tag of the reschedule form, whatever order its attributes print in. */
    private static String input(String html, String name) {
        Matcher m = Pattern.compile("<input[^>]*name=\"" + name + "\"[^>]*>").matcher(html);
        assertTrue(m.find(), "no " + name + " input in: " + html);
        return m.group();
    }

    private static String today() {
        return LocalDate.now().toString();
    }

    private void assertMinIsToday(String html) {
        assertTrue(input(html, "preferredDate").contains("min=\"" + today() + "\""), input(html, "preferredDate"));
    }

    // ---- Admin list --------------------------------------------------------------------------------------

    @Test
    void theAdminListModalHasTodayAsMinAndPrefillsAStoredSlotThatIsStillAhead() throws Exception {
        String html = render(get("/appointment").principal(admin));

        assertMinIsToday(html);
        assertTrue(input(html, "preferredDate").contains("value=\"" + LocalDate.now().plusDays(10) + "\""),
                input(html, "preferredDate"));
        assertTrue(input(html, "preferredTime").contains("value=\"14:30\""), input(html, "preferredTime"));
    }

    @Test
    void theAdminListModalPrefillsNothingWhenTheStoredDateHasPassed() throws Exception {
        appointment.setPreferredDate(LocalDate.now().minusDays(20));

        String html = render(get("/appointment").principal(admin));

        assertMinIsToday(html);
        assertTrue(input(html, "preferredDate").contains("value=\"\""), input(html, "preferredDate"));
        assertTrue(input(html, "preferredTime").contains("value=\"\""), input(html, "preferredTime"));
    }

    @Test
    void theAdminListShowsTheRefusalMessageItWasRedirectedWith() throws Exception {
        String html = render(get("/appointment").principal(admin).flashAttr("rescheduleError", MESSAGE));

        assertTrue(html.contains("alert alert-danger"), html);
        assertTrue(html.contains(MESSAGE), html);
    }

    @Test
    void theAdminListShowsNoBannerWhenNothingWasRefused() throws Exception {
        String html = render(get("/appointment").principal(admin));

        assertFalse(html.contains("was not rescheduled"), html);
        assertFalse(html.contains("alert alert-danger"), html);
    }

    // ---- Customer list -----------------------------------------------------------------------------------

    @Test
    void theCustomerListModalHasTodayAsMinAndPrefillsTheStoredSlot() throws Exception {
        String html = render(get("/appointment").principal(owner));

        assertTrue(html.contains("rescheduleModal50"), html);
        assertMinIsToday(html);
        assertTrue(input(html, "preferredDate").contains("value=\"" + LocalDate.now().plusDays(10) + "\""),
                input(html, "preferredDate"));
        assertTrue(input(html, "preferredTime").contains("value=\"14:30\""), input(html, "preferredTime"));
    }

    @Test
    void theCustomerListShowsTheRefusalMessageItWasRedirectedWith() throws Exception {
        String html = render(get("/appointment").principal(owner).flashAttr("rescheduleError", MESSAGE));

        assertTrue(html.contains(MESSAGE), html);
    }

    // ---- Admin appointment page --------------------------------------------------------------------------

    @Test
    void theAppointmentPageModalHasTodayAsMinAndPrefillsAStoredSlotThatIsStillAhead() throws Exception {
        String html = render(get("/appointment/50").principal(admin));

        assertTrue(html.contains("rescheduleApptModal"), html);
        assertMinIsToday(html);
        assertTrue(input(html, "preferredDate").contains("value=\"" + LocalDate.now().plusDays(10) + "\""),
                input(html, "preferredDate"));
        assertTrue(input(html, "preferredTime").contains("value=\"14:30\""), input(html, "preferredTime"));
    }

    @Test
    void theAppointmentPageModalPrefillsNothingWhenTheStoredDateHasPassed() throws Exception {
        appointment.setPreferredDate(LocalDate.now().minusDays(20));

        String html = render(get("/appointment/50").principal(admin));

        assertMinIsToday(html);
        assertTrue(input(html, "preferredDate").contains("value=\"\""), input(html, "preferredDate"));
        assertTrue(input(html, "preferredTime").contains("value=\"\""), input(html, "preferredTime"));
    }

    @Test
    void anExpiredBookingsModalAlsoOffersABlankFormForTheAdminToRebook() throws Exception {
        appointment.setStatus(Appointment.Status.EXPIRED);
        appointment.setPreferredDate(LocalDate.now().minusDays(20));

        String html = render(get("/appointment/50").principal(admin));

        assertTrue(input(html, "preferredDate").contains("value=\"\""), input(html, "preferredDate"));
        assertMinIsToday(html);
    }
}
