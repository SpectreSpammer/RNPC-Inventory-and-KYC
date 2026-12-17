package com.rnpc.inventory.controller;

import com.rnpc.inventory.entity.Appointment;
import com.rnpc.inventory.entity.Client;
import com.rnpc.inventory.entity.User;
import com.rnpc.inventory.service.AppointmentService;
import com.rnpc.inventory.service.AppointmentService.RescheduleResult;
import com.rnpc.inventory.service.ClientService;
import com.rnpc.inventory.service.NotificationService;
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

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.flash;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Appointments batch, step 3: the reschedule route says why when it refuses. The message travels as the
 * {@code rescheduleError} flash attribute to the list the form returns to; a successful move sends none and
 * still notifies the other side. Standalone MockMvc over a mocked service, no Spring context.
 */
class RescheduleFeedbackControllerTest {

    private static final String OWNER = "owner@example.com";

    private final AppointmentService appointments = mock(AppointmentService.class);
    private final NotificationService notifications = mock(NotificationService.class);

    private MockMvc mvc;

    private final Authentication admin = token("admin@example.com", "ROLE_ADMIN");
    private final Authentication owner = token(OWNER, "ROLE_CUSTOMER");

    private static Authentication token(String name, String role) {
        return new UsernamePasswordAuthenticationToken(name, "x", List.of(new SimpleGrantedAuthority(role)));
    }

    @BeforeEach
    void setUp() {
        User account = new User();
        account.setUsername(OWNER);
        Client client = new Client();
        client.setClientId(7L);
        client.setUser(account);
        Appointment appointment = new Appointment();
        appointment.setAppointmentId(5L);
        appointment.setClient(client);
        appointment.setPreferredDate(LocalDate.of(2027, 1, 20));
        appointment.setPreferredTime(LocalTime.of(10, 0));
        when(appointments.getAppointmentById(5L)).thenReturn(appointment);

        mvc = MockMvcBuilders.standaloneSetup(
                new AppointmentController(mock(ClientService.class), appointments,
                        mock(RepairRecordService.class), mock(UserService.class), notifications)).build();
    }

    private MockHttpServletRequestBuilder reschedule(Authentication who) {
        MockHttpServletRequestBuilder request = put("/appointment/reschedule/5")
                .param("preferredDate", "2027-01-20").param("preferredTime", "10:00");
        return who == null ? request : request.principal(who);
    }

    private static String said(RescheduleResult result) {
        return "The appointment was not rescheduled. " + result.getMessage();
    }

    // ---- Refusals: each reason reaches the person --------------------------------------------------------

    @Test
    void anAdminRefusedForAPastDateSeesTheDateReason() throws Exception {
        when(appointments.rescheduleAsAdmin(eq(5L), any(), any())).thenReturn(RescheduleResult.DATE_PASSED);

        mvc.perform(reschedule(admin))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/appointment"))
                .andExpect(flash().attribute("rescheduleError", said(RescheduleResult.DATE_PASSED)));
        verify(notifications, never()).notifyCustomer(any(), anyString(), any(), any());
    }

    @Test
    void anAdminRefusedForATimeThatHasGoneSeesTheTimeReason() throws Exception {
        when(appointments.rescheduleAsAdmin(eq(5L), any(), any())).thenReturn(RescheduleResult.TIME_PASSED);

        mvc.perform(reschedule(admin))
                .andExpect(flash().attribute("rescheduleError", said(RescheduleResult.TIME_PASSED)));
    }

    @Test
    void anAdminRefusedForACancelledAppointmentSeesThatReason() throws Exception {
        when(appointments.rescheduleAsAdmin(eq(5L), any(), any())).thenReturn(RescheduleResult.CANCELLED);

        mvc.perform(reschedule(admin))
                .andExpect(flash().attribute("rescheduleError", said(RescheduleResult.CANCELLED)));
    }

    @Test
    void aCustomerInsideTheCutoffSeesTheTwelveHourReason() throws Exception {
        when(appointments.rescheduleAsCustomer(eq(5L), eq(OWNER), any(), any())).thenReturn(RescheduleResult.TOO_CLOSE);

        mvc.perform(reschedule(owner))
                .andExpect(redirectedUrl("/appointment"))
                .andExpect(flash().attribute("rescheduleError", said(RescheduleResult.TOO_CLOSE)));
        verify(notifications, never()).notifyAdmin(anyString(), any(), any());
    }

    @Test
    void aCustomerOfAnExpiredBookingIsToldToMessageTheShop() throws Exception {
        when(appointments.rescheduleAsCustomer(eq(5L), eq(OWNER), any(), any())).thenReturn(RescheduleResult.EXPIRED);

        mvc.perform(reschedule(owner))
                .andExpect(flash().attribute("rescheduleError", said(RescheduleResult.EXPIRED)));
    }

    @Test
    void aSignedOutVisitorIsRefusedWithoutTheServiceBeingAsked() throws Exception {
        mvc.perform(reschedule(null))
                .andExpect(status().is3xxRedirection())
                .andExpect(flash().attribute("rescheduleError", said(RescheduleResult.NOT_YOURS)));
        verify(appointments, never()).rescheduleAsCustomer(any(), any(), any(), any());
        verify(appointments, never()).rescheduleAsAdmin(any(), any(), any());
    }

    // ---- A valid move: no error, and the other side is told ----------------------------------------------

    @Test
    void anAdminMoveSendsNoErrorAndNotifiesTheCustomer() throws Exception {
        when(appointments.rescheduleAsAdmin(eq(5L), any(), any())).thenReturn(RescheduleResult.DONE);

        mvc.perform(reschedule(admin))
                .andExpect(redirectedUrl("/appointment"))
                .andExpect(flash().attributeCount(0));
        verify(notifications).notifyCustomer(any(), anyString(), any(), eq(5L));
    }

    @Test
    void aCustomerMoveSendsNoErrorAndNotifiesTheShop() throws Exception {
        when(appointments.rescheduleAsCustomer(eq(5L), eq(OWNER), any(), any())).thenReturn(RescheduleResult.DONE);

        mvc.perform(reschedule(owner))
                .andExpect(redirectedUrl("/appointment"))
                .andExpect(flash().attributeCount(0));
        verify(notifications).notifyAdmin(anyString(), any(), eq(5L));
    }
}
