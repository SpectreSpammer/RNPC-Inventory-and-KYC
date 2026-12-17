package com.rnpc.inventory.templates;

import com.rnpc.inventory.config.GlobalNavAttributes;
import com.rnpc.inventory.controller.AppointmentController;
import com.rnpc.inventory.dto.CalendarDay;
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
import org.springframework.web.util.HtmlUtils;
import org.thymeleaf.spring6.SpringTemplateEngine;
import org.thymeleaf.spring6.view.ThymeleafViewResolver;
import org.thymeleaf.templatemode.TemplateMode;
import org.thymeleaf.templateresolver.ClassLoaderTemplateResolver;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.Date;
import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

/**
 * Appointments batch, step 1: every appointment page and the calendar, rendered with the real controller
 * and templates over a mocked service, for a booking whose status is EXPIRED (and a few that are not).
 * The expired badge, the Expired card, the missed-appointment sentence, and the actions an expired
 * booking must not offer (Confirm, Cancel) or must keep (the admin's Reschedule).
 */
class ExpiredAppointmentRenderTest {

    private static final String OWNER = "owner@example.com";
    private static final String SENTENCE = "You missed your appointment on Oct 03, 2026 at 02:30 PM. Your "
            + "reservation fee isn't refunded — message the shop and we'll rebook it for you.";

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
        appointment.setStatus(Appointment.Status.EXPIRED);
        appointment.setPaymentMethod(Order.PaymentMethod.GCASH);
        appointment.setReferenceNumber("REF-123");
        appointment.setRefundStatus(Appointment.RefundStatus.NOT_REFUNDABLE);
        appointment.setPreferredDate(LocalDate.of(2026, 10, 3));
        appointment.setPreferredTime(LocalTime.of(14, 30));
        appointment.setCreatedAt(new Date());
        appointment.setTypedContact(TypedContact.of("Juan Typed", "09171112222", "juan@example.com", "2 Typed Road"));
        when(appointments.getAppointmentById(50L)).thenReturn(appointment);
        when(appointments.getAllAppointments()).thenReturn(List.of(appointment));
        when(appointments.getAppointmentsForUser(OWNER)).thenReturn(List.of(appointment));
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

    private static boolean hasExpiredCard(String html, int count) {
        return Pattern.compile("Expired</p>\\s*<p class=\"stat-value\">" + count + "</p>").matcher(html).find();
    }

    // ---- The admin list ----------------------------------------------------------------------------------

    @Test
    void theAdminListShowsAnExpiredBadgeAndAnExpiredCard() throws Exception {
        String html = render(get("/appointment").principal(admin));

        assertTrue(html.contains("badge-pill badge-expired\">Expired</span>"), html);
        // The badge fragment's fallback span, not the stylesheet rule that is always on the page.
        assertFalse(html.contains("badge-pill badge-unknown"), html);
        assertTrue(hasExpiredCard(html, 1), html);
    }

    @Test
    void theAdminListOffersRescheduleButNotConfirmOrCancelOnAnExpiredBooking() throws Exception {
        String html = render(get("/appointment").principal(admin));

        assertTrue(html.contains("rescheduleModal50"), html);
        assertFalse(html.contains("/appointment/confirm/50"), html);
        assertFalse(html.contains("/appointment/cancel/50"), html);
    }

    @Test
    void aPendingBookingStillOffersConfirmCancelAndReschedule() throws Exception {
        appointment.setStatus(Appointment.Status.PENDING);
        appointment.setRefundStatus(Appointment.RefundStatus.NOT_APPLICABLE);

        String html = render(get("/appointment").principal(admin));

        assertTrue(html.contains("/appointment/confirm/50"), html);
        assertTrue(html.contains("/appointment/cancel/50"), html);
        assertTrue(html.contains("rescheduleModal50"), html);
        assertTrue(hasExpiredCard(html, 0), html);
    }

    // ---- The customer list -------------------------------------------------------------------------------

    @Test
    void theCustomerListShowsTheExpiredBadgeCardAndPointsToTheShop() throws Exception {
        String html = render(get("/appointment").principal(owner));

        assertTrue(html.contains("badge-pill badge-expired\">Expired</span>"), html);
        assertTrue(hasExpiredCard(html, 1), html);
        assertTrue(html.contains("Message the shop to rebook"), html);
        assertFalse(html.contains("Cannot cancel (within 12h)"), html);
        assertFalse(html.contains("rescheduleModal50"), html);
        assertFalse(html.contains("/appointment/cancel/50"), html);
    }

    @Test
    void aPastBookingThatIsNotCancelledNoLongerSaysWithin12Hours() throws Exception {
        appointment.setStatus(Appointment.Status.CONFIRMED);
        appointment.setPreferredDate(LocalDate.now().minusDays(20));

        String html = render(get("/appointment").principal(owner));

        assertTrue(html.contains("Appointment time has passed"), html);
        assertFalse(html.contains("Cannot cancel (within 12h)"), html);
    }

    @Test
    void aBookingStillAheadButInsideTheCutoffKeepsTheWithin12HoursWording() throws Exception {
        LocalDateTime soon = LocalDateTime.now().plusHours(2);
        appointment.setStatus(Appointment.Status.CONFIRMED);
        appointment.setPreferredDate(soon.toLocalDate());
        appointment.setPreferredTime(soon.toLocalTime());

        String html = render(get("/appointment").principal(owner));

        assertTrue(html.contains("Cannot cancel (within 12h)"), html);
        assertFalse(html.contains("Appointment time has passed"), html);
    }

    // ---- The appointment page and its pop-up -------------------------------------------------------------

    @Test
    void theAppointmentPageAndPopUpShowTheMissedSentenceToTheGuestWhoBookedAndToTheOwner() throws Exception {
        MockHttpSession guest = new MockHttpSession();
        RecordAccess.rememberPlacedAppointment(guest, 50L);

        for (String html : new String[]{
                render(get("/appointment/50").session(guest)),
                render(get("/appointment/50").principal(owner)),
                render(get("/appointment/50/modal").principal(owner))}) {
            assertTrue(HtmlUtils.htmlUnescape(html).contains(SENTENCE), html);
            assertTrue(html.contains("appointment-status-expired"), html);
        }
    }

    @Test
    void anAppointmentThatIsNotExpiredShowsNoMissedSentence() throws Exception {
        appointment.setStatus(Appointment.Status.PENDING);

        String html = HtmlUtils.htmlUnescape(render(get("/appointment/50").principal(owner)));

        assertFalse(html.contains("You missed your appointment"), html);
    }

    @Test
    void theAdminPageOffersRescheduleButNoCancelAndExplainsTheKeptFee() throws Exception {
        String html = render(get("/appointment/50").principal(admin));

        assertTrue(html.contains("rescheduleApptModal"), html);
        assertFalse(html.contains("/appointment/cancel/50"), html);
        assertFalse(html.contains("/appointment/confirm/50"), html);
        assertTrue(html.contains("The reservation fee is kept because the appointment was missed."), html);
        assertFalse(html.contains("within 5 hours"), html);
    }

    @Test
    void aCancelledNonRefundableBookingKeepsTheOriginalRefundWording() throws Exception {
        appointment.setStatus(Appointment.Status.CANCELLED);

        String html = render(get("/appointment/50").principal(admin));

        assertTrue(html.contains("within 5 hours of the scheduled time"), html);
        assertFalse(html.contains("because the appointment was missed"), html);
    }

    // ---- The calendar ------------------------------------------------------------------------------------

    @Test
    void theCalendarDrawsAnExpiredChipAndListsExpiredInTheLegend() throws Exception {
        String html = render(get("/appointment/calendar").principal(admin));

        assertTrue(html.contains("search-result-link status-expired"), html);
        assertTrue(html.contains("dot dot-expired"), html);
        assertTrue(html.contains("Expired</span>"), html);
    }
}
