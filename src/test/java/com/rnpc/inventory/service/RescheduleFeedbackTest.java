package com.rnpc.inventory.service;

import com.rnpc.inventory.entity.Appointment;
import com.rnpc.inventory.entity.Client;
import com.rnpc.inventory.entity.Order;
import com.rnpc.inventory.entity.User;
import com.rnpc.inventory.repository.AppointmentRepository;
import com.rnpc.inventory.service.AppointmentService.RescheduleResult;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Appointments batch, step 3: a reschedule that is refused says why, instead of changing nothing in
 * silence. One test per refusal (admin and customer), one for a valid move each, and the prefill rule the
 * three reschedule forms share. Mocked repository, no Spring context.
 *
 * "Already gone today" is {@code LocalTime.MIDNIGHT} and "still to come today" is {@code LocalTime.MAX}, so
 * neither test depends on the time of day it runs.
 */
class RescheduleFeedbackTest {

    private static final String OWNER = "owner@example.com";

    private final AppointmentRepository repo = mock(AppointmentRepository.class);
    private final AppointmentService service = new AppointmentService(repo, mock(RepairRecordService.class));

    private Appointment appointment;

    @BeforeEach
    void setUp() {
        User account = new User();
        account.setUsername(OWNER);
        Client client = new Client();
        client.setClientId(7L);
        client.setUser(account);

        // A healthy booking: PENDING, a week away, paid. Each test breaks exactly one thing.
        appointment = new Appointment();
        appointment.setAppointmentId(1L);
        appointment.setClient(client);
        appointment.setStatus(Appointment.Status.PENDING);
        appointment.setPaymentMethod(Order.PaymentMethod.GCASH);
        appointment.setRefundStatus(Appointment.RefundStatus.NOT_APPLICABLE);
        appointment.setPreferredDate(LocalDate.now().plusDays(7));
        appointment.setPreferredTime(LocalTime.of(14, 30));
        when(repo.findById(1L)).thenReturn(Optional.of(appointment));
    }

    private void assertUntouched(LocalDate date, LocalTime time, Appointment.Status status) {
        assertEquals(date, appointment.getPreferredDate());
        assertEquals(time, appointment.getPreferredTime());
        assertEquals(status, appointment.getStatus());
        verify(repo, never()).save(any());
    }

    // ---- Admin: each refusal -----------------------------------------------------------------------------

    @Test
    void anAdminRescheduleToAPastDateIsRefusedWithTheDateReasonAndChangesNothing() {
        LocalDate before = appointment.getPreferredDate();

        RescheduleResult result = service.rescheduleAsAdmin(1L, LocalDate.now().minusDays(1), LocalTime.of(10, 0));

        assertEquals(RescheduleResult.DATE_PASSED, result);
        assertUntouched(before, LocalTime.of(14, 30), Appointment.Status.PENDING);
    }

    @Test
    void anAdminRescheduleToTodayWithATimeThatHasGoneIsRefusedWithTheTimeReason() {
        LocalDate before = appointment.getPreferredDate();

        RescheduleResult result = service.rescheduleAsAdmin(1L, LocalDate.now(), LocalTime.MIDNIGHT);

        assertEquals(RescheduleResult.TIME_PASSED, result);
        assertUntouched(before, LocalTime.of(14, 30), Appointment.Status.PENDING);
    }

    @Test
    void anAdminCannotRescheduleACancelledAppointmentAndIsToldSo() {
        appointment.setStatus(Appointment.Status.CANCELLED);

        RescheduleResult result = service.rescheduleAsAdmin(1L, LocalDate.now().plusDays(3), LocalTime.of(10, 0));

        assertEquals(RescheduleResult.CANCELLED, result);
        assertUntouched(appointment.getPreferredDate(), LocalTime.of(14, 30), Appointment.Status.CANCELLED);
    }

    // ---- Admin: a valid move -----------------------------------------------------------------------------

    @Test
    void anAdminRescheduleToALaterDateSavesTheNewSlotAndReturnsToPending() {
        appointment.setStatus(Appointment.Status.CONFIRMED);
        LocalDate newDate = LocalDate.now().plusDays(10);

        RescheduleResult result = service.rescheduleAsAdmin(1L, newDate, LocalTime.of(9, 15));

        assertEquals(RescheduleResult.DONE, result);
        assertTrue(result.isDone());
        assertEquals(newDate, appointment.getPreferredDate());
        assertEquals(LocalTime.of(9, 15), appointment.getPreferredTime());
        assertEquals(Appointment.Status.PENDING, appointment.getStatus());
        verify(repo).save(appointment);
    }

    @Test
    void anAdminRescheduleToALaterTimeTodayIsAccepted() {
        RescheduleResult result = service.rescheduleAsAdmin(1L, LocalDate.now(), LocalTime.MAX);

        assertEquals(RescheduleResult.DONE, result);
        assertEquals(LocalDate.now(), appointment.getPreferredDate());
        verify(repo).save(appointment);
    }

    // ---- Customer: each refusal --------------------------------------------------------------------------

    @Test
    void aCustomerWhoDoesNotOwnTheAppointmentIsRefusedWithoutLeakingAnythingElse() {
        // Not-yours wins over every other reason, so a stranger cannot learn the booking's state.
        appointment.setStatus(Appointment.Status.CANCELLED);

        RescheduleResult result = service.rescheduleAsCustomer(1L, "someone@else.com",
                LocalDate.now().plusDays(10), LocalTime.of(9, 0));

        assertEquals(RescheduleResult.NOT_YOURS, result);
        verify(repo, never()).save(any());
    }

    @Test
    void aCustomerCannotRescheduleACancelledAppointment() {
        appointment.setStatus(Appointment.Status.CANCELLED);

        assertEquals(RescheduleResult.CANCELLED,
                service.rescheduleAsCustomer(1L, OWNER, LocalDate.now().plusDays(10), LocalTime.of(9, 0)));
        verify(repo, never()).save(any());
    }

    @Test
    void aCustomerCannotRescheduleAnExpiredAppointmentAndIsToldToMessageTheShop() {
        appointment.setStatus(Appointment.Status.EXPIRED);

        RescheduleResult result = service.rescheduleAsCustomer(1L, OWNER, LocalDate.now().plusDays(10),
                LocalTime.of(9, 0));

        assertEquals(RescheduleResult.EXPIRED, result);
        assertTrue(result.getMessage().contains("Message the shop"), result.getMessage());
        verify(repo, never()).save(any());
    }

    @Test
    void aCustomerInsideTheTwelveHourCutoffIsToldWhy() {
        LocalDateTime soon = LocalDateTime.now().plusHours(2);
        appointment.setPreferredDate(soon.toLocalDate());
        appointment.setPreferredTime(soon.toLocalTime());

        RescheduleResult result = service.rescheduleAsCustomer(1L, OWNER, LocalDate.now().plusDays(10),
                LocalTime.of(9, 0));

        assertEquals(RescheduleResult.TOO_CLOSE, result);
        assertTrue(result.getMessage().contains("12 hours"), result.getMessage());
        verify(repo, never()).save(any());
    }

    @Test
    void aCustomerWhoseBookingHasAlreadyPassedIsToldWhyToo() {
        appointment.setPreferredDate(LocalDate.now().minusDays(3));

        assertEquals(RescheduleResult.TOO_CLOSE,
                service.rescheduleAsCustomer(1L, OWNER, LocalDate.now().plusDays(10), LocalTime.of(9, 0)));
        verify(repo, never()).save(any());
    }

    @Test
    void aCustomerPickingAPastDateIsToldTheDateHasPassed() {
        assertEquals(RescheduleResult.DATE_PASSED,
                service.rescheduleAsCustomer(1L, OWNER, LocalDate.now().minusDays(1), LocalTime.of(9, 0)));
        verify(repo, never()).save(any());
    }

    @Test
    void aCustomerPickingTodayWithATimeThatHasGoneIsToldTheTimeHasPassed() {
        assertEquals(RescheduleResult.TIME_PASSED,
                service.rescheduleAsCustomer(1L, OWNER, LocalDate.now(), LocalTime.MIDNIGHT));
        verify(repo, never()).save(any());
    }

    // ---- Customer: a valid move --------------------------------------------------------------------------

    @Test
    void aCustomerRescheduleToALaterSlotSavesItAndReturnsToPending() {
        appointment.setStatus(Appointment.Status.CONFIRMED);
        LocalDate newDate = LocalDate.now().plusDays(12);

        RescheduleResult result = service.rescheduleAsCustomer(1L, OWNER, newDate, LocalTime.of(11, 0));

        assertEquals(RescheduleResult.DONE, result);
        assertEquals(newDate, appointment.getPreferredDate());
        assertEquals(LocalTime.of(11, 0), appointment.getPreferredTime());
        assertEquals(Appointment.Status.PENDING, appointment.getStatus());
        assertEquals(Order.PaymentMethod.GCASH, appointment.getPaymentMethod());
        verify(repo).save(appointment);
    }

    // ---- Every refusal carries a sentence; success carries none ------------------------------------------

    @Test
    void everyRefusalHasAMessageAndOnlyDoneHasNone() {
        for (RescheduleResult result : RescheduleResult.values()) {
            if (result == RescheduleResult.DONE) {
                assertEquals(null, result.getMessage());
                assertTrue(result.isDone());
            } else {
                assertNotNull(result.getMessage(), result.name());
                assertFalse(result.getMessage().isBlank(), result.name());
                assertFalse(result.isDone(), result.name());
            }
        }
    }

    // ---- What the forms prefill --------------------------------------------------------------------------

    @Test
    void theFormsPrefillTheStoredSlotWhileItIsStillAhead() {
        appointment.setPreferredDate(LocalDate.now().plusDays(7));
        appointment.setPreferredTime(LocalTime.of(14, 30));

        assertEquals(LocalDate.now().plusDays(7).toString(), appointment.getReschedulePrefillDate());
        assertEquals("14:30", appointment.getReschedulePrefillTime());
    }

    @Test
    void theFormsPrefillNothingWhenTheStoredDateIsAlreadyPast() {
        appointment.setPreferredDate(LocalDate.now().minusDays(2));

        assertEquals("", appointment.getReschedulePrefillDate());
        assertEquals("", appointment.getReschedulePrefillTime());
    }

    @Test
    void whenTodaysSlotHasGoneTheDateIsKeptButTheTimeIsBlank() {
        appointment.setPreferredDate(LocalDate.now());
        appointment.setPreferredTime(LocalTime.MIDNIGHT);

        assertEquals(LocalDate.now().toString(), appointment.getReschedulePrefillDate());
        assertEquals("", appointment.getReschedulePrefillTime());
    }
}
