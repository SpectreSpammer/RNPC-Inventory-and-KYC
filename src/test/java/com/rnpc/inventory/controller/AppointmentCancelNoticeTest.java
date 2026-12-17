package com.rnpc.inventory.controller;

import com.rnpc.inventory.entity.Appointment;
import com.rnpc.inventory.entity.Client;
import com.rnpc.inventory.entity.Notification;
import com.rnpc.inventory.entity.User;
import com.rnpc.inventory.service.AppointmentService;
import com.rnpc.inventory.service.ClientService;
import com.rnpc.inventory.service.NotificationService;
import com.rnpc.inventory.service.RepairRecordService;
import com.rnpc.inventory.service.UserService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

/**
 * Appointments batch, step 5: the customer's cancellation notice gives the real reason the payment is not
 * refundable. A revived booking whose fee was kept when it expired must not be told it was "within 5 hours"
 * or "already confirmed". Standalone MockMvc over a mocked service; the service's own effect is simulated by
 * the answer to {@code cancelAppointment}.
 */
class AppointmentCancelNoticeTest {

    private final AppointmentService appointments = mock(AppointmentService.class);
    private final NotificationService notifications = mock(NotificationService.class);
    private final Authentication admin = new UsernamePasswordAuthenticationToken("admin@example.com", "x",
            List.of(new SimpleGrantedAuthority("ROLE_ADMIN")));

    private MockMvc mvc;
    private User account;
    private Appointment appointment;

    @BeforeEach
    void setUp() {
        account = new User();
        account.setUsername("owner@example.com");
        Client client = new Client();
        client.setClientId(7L);
        client.setUser(account);
        appointment = new Appointment();
        appointment.setAppointmentId(5L);
        appointment.setClient(client);
        appointment.setPreferredDate(LocalDate.of(2027, 1, 20));
        appointment.setPreferredTime(LocalTime.of(10, 0));
        when(appointments.getAppointmentById(5L)).thenReturn(appointment);

        mvc = MockMvcBuilders.standaloneSetup(new AppointmentController(mock(ClientService.class), appointments,
                mock(RepairRecordService.class), mock(UserService.class), notifications)).build();
    }

    /** Cancels booking 5 as the admin, with the booking in the given state before and after the service ran. */
    private String cancel(Appointment.Status statusBefore, Appointment.RefundStatus refundBefore,
                          Appointment.RefundStatus refundAfter) throws Exception {
        appointment.setStatus(statusBefore);
        appointment.setRefundStatus(refundBefore);
        doAnswer(call -> {
            appointment.setStatus(Appointment.Status.CANCELLED);
            appointment.setRefundStatus(refundAfter);
            return true;
        }).when(appointments).cancelAppointment(5L);

        mvc.perform(put("/appointment/cancel/5").principal(admin));

        ArgumentCaptor<String> message = ArgumentCaptor.forClass(String.class);
        verify(notifications).notifyCustomer(eq(account), message.capture(),
                eq(Notification.EntityType.APPOINTMENT), eq(5L));
        return message.getValue();
    }

    @Test
    void aRevivedBookingIsToldItsFeeWasAlreadyKeptNotThatItWasWithinFiveHours() throws Exception {
        String notice = cancel(Appointment.Status.PENDING, Appointment.RefundStatus.NOT_REFUNDABLE,
                Appointment.RefundStatus.NOT_REFUNDABLE);

        assertTrue(notice.contains("already kept after a missed appointment"), notice);
        assertFalse(notice.contains("within 5 hours"), notice);
        assertFalse(notice.contains("already confirmed"), notice);
    }

    @Test
    void aRevivedAndConfirmedBookingIsStillToldTheRealReason() throws Exception {
        String notice = cancel(Appointment.Status.CONFIRMED, Appointment.RefundStatus.NOT_REFUNDABLE,
                Appointment.RefundStatus.NOT_REFUNDABLE);

        assertTrue(notice.contains("already kept after a missed appointment"), notice);
        assertFalse(notice.contains("already confirmed"), notice);
    }

    @Test
    void aConfirmedBookingCancelledForTheFirstTimeKeepsTheConfirmedWording() throws Exception {
        String notice = cancel(Appointment.Status.CONFIRMED, Appointment.RefundStatus.NOT_APPLICABLE,
                Appointment.RefundStatus.NOT_REFUNDABLE);

        assertTrue(notice.contains("Since the schedule was already confirmed"), notice);
    }

    @Test
    void aPendingBookingCancelledInsideFiveHoursKeepsTheFiveHourWording() throws Exception {
        String notice = cancel(Appointment.Status.PENDING, Appointment.RefundStatus.NOT_APPLICABLE,
                Appointment.RefundStatus.NOT_REFUNDABLE);

        assertTrue(notice.contains("Since this was within 5 hours of the scheduled time"), notice);
    }

    @Test
    void aBookingCancelledWithARefundOwedKeepsTheEligibleWording() throws Exception {
        String notice = cancel(Appointment.Status.PENDING, Appointment.RefundStatus.NOT_APPLICABLE,
                Appointment.RefundStatus.PENDING);

        assertTrue(notice.contains("eligible for a refund"), notice);
    }

    @Test
    void aBookingWithNoPaymentJustSaysItWasCancelled() throws Exception {
        String notice = cancel(Appointment.Status.PENDING, Appointment.RefundStatus.NOT_APPLICABLE,
                Appointment.RefundStatus.NOT_APPLICABLE);

        assertEquals("Your appointment on 2027-01-20 10:00 has been cancelled.", notice);
        verify(appointments).cancelAppointment(any());
    }
}
