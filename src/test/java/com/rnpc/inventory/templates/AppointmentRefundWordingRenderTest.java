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
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.util.HtmlUtils;
import org.thymeleaf.spring6.SpringTemplateEngine;
import org.thymeleaf.spring6.view.ThymeleafViewResolver;
import org.thymeleaf.templatemode.TemplateMode;
import org.thymeleaf.templateresolver.ClassLoaderTemplateResolver;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.Date;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

/**
 * Appointments batch, step 5: the refund block on the appointment page explains the real reason a payment is
 * not refundable. A revived booking (live, with its fee kept at expiry) must not read "cancelled within 5
 * hours or already confirmed", and the missed sentence only mentions a fee when there is one.
 */
class AppointmentRefundWordingRenderTest {

    private final AppointmentService appointments = mock(AppointmentService.class);
    private final UserService users = mock(UserService.class);
    private final Authentication admin = new UsernamePasswordAuthenticationToken("admin@example.com", "x",
            List.of(new SimpleGrantedAuthority("ROLE_ADMIN")));

    private MockMvc mvc;
    private Appointment appointment;

    @BeforeEach
    void setUp() {
        User account = new User();
        account.setUsername("owner@example.com");
        account.setFullName("Account Holder");
        when(users.findByUsername("owner@example.com")).thenReturn(Optional.of(account));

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
        appointment.setRefundStatus(Appointment.RefundStatus.NOT_REFUNDABLE);
        appointment.setPreferredDate(LocalDate.now().plusDays(10));
        appointment.setPreferredTime(LocalTime.of(14, 30));
        appointment.setCreatedAt(new Date());
        appointment.setTypedContact(TypedContact.of("Juan Typed", "09171112222", "juan@example.com", "2 Typed Road"));
        when(appointments.getAppointmentById(50L)).thenReturn(appointment);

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

    private String page() throws Exception {
        var response = mvc.perform(get("/appointment/50").principal(admin)).andReturn().getResponse();
        assertEquals(200, response.getStatus());
        return HtmlUtils.htmlUnescape(response.getContentAsString()).replaceAll("\\s+", " ");
    }

    private static final String REVIVED = "The reservation fee was kept after an earlier appointment was missed.";
    private static final String CANCELLED_OLD = "within 5 hours of the scheduled time";

    @Test
    void aRevivedPendingBookingExplainsTheKeptFeeNotTheCancellationRules() throws Exception {
        String html = page();

        assertTrue(html.contains(REVIVED), html);
        assertFalse(html.contains("within 5 hours"), html);
        assertFalse(html.contains("already confirmed"), html);
    }

    @Test
    void aRevivedConfirmedBookingExplainsItTheSameWay() throws Exception {
        appointment.setStatus(Appointment.Status.CONFIRMED);

        String html = page();

        assertTrue(html.contains(REVIVED), html);
        assertFalse(html.contains("within 5 hours"), html);
    }

    @Test
    void aCancelledNonRefundableBookingKeepsTheOldReasonsAndAddsTheKeptFeeOne() throws Exception {
        appointment.setStatus(Appointment.Status.CANCELLED);

        String html = page();

        assertTrue(html.contains(CANCELLED_OLD), html);
        assertTrue(html.contains("the schedule was already confirmed before cancellation"), html);
        assertTrue(html.contains("already been kept after a missed appointment"), html);
        assertFalse(html.contains(REVIVED), html);
    }

    @Test
    void anExpiredBookingStillSaysTheFeeIsKeptBecauseItWasMissed() throws Exception {
        appointment.setStatus(Appointment.Status.EXPIRED);

        String html = page();

        assertTrue(html.contains("The reservation fee is kept because the appointment was missed."), html);
        assertFalse(html.contains(REVIVED), html);
        assertFalse(html.contains("within 5 hours"), html);
    }

    @Test
    void anExpiredBookingWithNoPaymentIsToldNothingAboutAFee() throws Exception {
        appointment.setStatus(Appointment.Status.EXPIRED);
        appointment.setPaymentMethod(null);
        appointment.setReferenceNumber(null);
        appointment.setRefundStatus(Appointment.RefundStatus.NOT_APPLICABLE);
        appointment.setPreferredDate(LocalDate.of(2026, 10, 3));

        String html = page();

        assertTrue(html.contains("You missed your appointment on Oct 03, 2026 at 02:30 PM. "
                + "Message the shop and we'll rebook it for you."), html);
        assertFalse(html.contains("Your reservation fee isn't refunded"), html);
    }
}
