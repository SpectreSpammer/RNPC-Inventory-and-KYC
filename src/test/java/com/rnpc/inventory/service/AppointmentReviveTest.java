package com.rnpc.inventory.service;

import com.rnpc.inventory.entity.Appointment;
import com.rnpc.inventory.entity.Client;
import com.rnpc.inventory.entity.Notification;
import com.rnpc.inventory.entity.Order;
import com.rnpc.inventory.entity.RepairRecord;
import com.rnpc.inventory.entity.User;
import com.rnpc.inventory.repository.AppointmentRepository;
import com.rnpc.inventory.repository.ClientRepository;
import com.rnpc.inventory.repository.NotificationRepository;
import com.rnpc.inventory.repository.RepairRecordRepository;
import com.rnpc.inventory.service.AppointmentService.RescheduleResult;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.Date;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Appointments batch, step 5: an admin revives an EXPIRED booking by rescheduling it. The refund guard
 * (a decided refund is never recalculated), the repair that comes back to PENDING only when it is safe to,
 * the repair's date following every reschedule, and the missed sentence that only mentions a fee that exists.
 * The real services run over mocked repositories; no Spring context.
 */
class AppointmentReviveTest {

    private static final String OWNER = "owner@example.com";

    private final AppointmentRepository appointmentRepo = mock(AppointmentRepository.class);
    private final RepairRecordRepository repairRepo = mock(RepairRecordRepository.class);
    private final NotificationRepository notificationRepo = mock(NotificationRepository.class);
    private final RepairRecordService repairs = new RepairRecordService(repairRepo, mock(ClientRepository.class));
    private final AppointmentService service = new AppointmentService(appointmentRepo, repairs);

    private User account;
    private Appointment appointment;
    private RepairRecord repair;

    @BeforeEach
    void setUp() {
        account = new User();
        account.setUsername(OWNER);
        Client client = new Client();
        client.setClientId(7L);
        client.setUser(account);

        // An expired booking: slot long gone, fee kept, and the repair the expiry closed.
        appointment = new Appointment();
        appointment.setAppointmentId(1L);
        appointment.setClient(client);
        appointment.setStatus(Appointment.Status.EXPIRED);
        appointment.setPaymentMethod(Order.PaymentMethod.GCASH);
        appointment.setReferenceNumber("REF-123");
        appointment.setRefundStatus(Appointment.RefundStatus.NOT_REFUNDABLE);
        appointment.setPreferredDate(LocalDate.now().minusDays(20));
        appointment.setPreferredTime(LocalTime.of(14, 30));
        when(appointmentRepo.findById(1L)).thenReturn(Optional.of(appointment));

        repair = new RepairRecord();
        repair.setRepairId(30L);
        repair.setClient(client);
        repair.setAppointment(appointment);
        repair.setStatus(RepairRecord.RepairStatus.CANCELLED);
        repair.setCost(0);
        repair.setRepairDate(dateOf(LocalDate.now().minusDays(20), LocalTime.of(14, 30)));
        when(repairRepo.findByAppointment_AppointmentId(1L)).thenReturn(List.of(repair));
    }

    private static Date dateOf(LocalDate date, LocalTime time) {
        return Date.from(date.atTime(time).atZone(ZoneId.systemDefault()).toInstant());
    }

    // ---- The refund guard --------------------------------------------------------------------------------

    @Test
    void cancellingARevivedBookingNeverTurnsItsKeptFeeIntoOneThatIsOwed() {
        appointment.setStatus(Appointment.Status.PENDING);
        appointment.setPreferredDate(LocalDate.now().plusDays(30)); // far out: a fresh cancel would owe a refund

        assertTrue(service.cancelAppointment(1L));

        assertEquals(Appointment.Status.CANCELLED, appointment.getStatus());
        assertEquals(Appointment.RefundStatus.NOT_REFUNDABLE, appointment.getRefundStatus());
    }

    @Test
    void theCustomersOwnCancelOfARevivedBookingKeepsTheFeeKeptToo() {
        appointment.setStatus(Appointment.Status.PENDING);
        appointment.setPreferredDate(LocalDate.now().plusDays(30));

        service.cancelAppointmentAsCustomer(1L, OWNER);

        assertEquals(Appointment.Status.CANCELLED, appointment.getStatus());
        assertEquals(Appointment.RefundStatus.NOT_REFUNDABLE, appointment.getRefundStatus());
    }

    @Test
    void repeatingACancelNeverRecalculatesARefundThatWasAlreadyDecided() {
        appointment.setStatus(Appointment.Status.CANCELLED);
        appointment.setPreferredDate(LocalDate.now().plusDays(30));

        // REFUNDED must not go back to owed ...
        appointment.setRefundStatus(Appointment.RefundStatus.REFUNDED);
        service.cancelAppointment(1L);
        assertEquals(Appointment.RefundStatus.REFUNDED, appointment.getRefundStatus());

        // ... NOT_REFUNDABLE must not become owed ...
        appointment.setRefundStatus(Appointment.RefundStatus.NOT_REFUNDABLE);
        service.cancelAppointment(1L);
        assertEquals(Appointment.RefundStatus.NOT_REFUNDABLE, appointment.getRefundStatus());

        // ... and an owed refund must not be turned into a lost one by a later repeat inside the 5 hours.
        LocalDateTime soon = LocalDateTime.now().plusHours(2);
        appointment.setPreferredDate(soon.toLocalDate());
        appointment.setPreferredTime(soon.toLocalTime());
        appointment.setRefundStatus(Appointment.RefundStatus.PENDING);
        service.cancelAppointment(1L);
        assertEquals(Appointment.RefundStatus.PENDING, appointment.getRefundStatus());
    }

    @Test
    void theFirstCancelOfAPaidBookingStillDecidesTheRefund() {
        appointment.setStatus(Appointment.Status.PENDING);
        appointment.setRefundStatus(Appointment.RefundStatus.NOT_APPLICABLE);

        // More than 5 hours out: owed.
        appointment.setPreferredDate(LocalDate.now().plusDays(30));
        service.cancelAppointment(1L);
        assertEquals(Appointment.RefundStatus.PENDING, appointment.getRefundStatus());

        // Within 5 hours: not refundable.
        LocalDateTime soon = LocalDateTime.now().plusHours(2);
        appointment.setStatus(Appointment.Status.PENDING);
        appointment.setRefundStatus(Appointment.RefundStatus.NOT_APPLICABLE);
        appointment.setPreferredDate(soon.toLocalDate());
        appointment.setPreferredTime(soon.toLocalTime());
        service.cancelAppointment(1L);
        assertEquals(Appointment.RefundStatus.NOT_REFUNDABLE, appointment.getRefundStatus());

        // Already confirmed: never refundable, however far out.
        appointment.setStatus(Appointment.Status.CONFIRMED);
        appointment.setRefundStatus(Appointment.RefundStatus.NOT_APPLICABLE);
        appointment.setPreferredDate(LocalDate.now().plusDays(30));
        service.cancelAppointment(1L);
        assertEquals(Appointment.RefundStatus.NOT_REFUNDABLE, appointment.getRefundStatus());
    }

    @Test
    void aCancelledBookingWithNoPaymentHasNoRefundDecisionAtAll() {
        appointment.setStatus(Appointment.Status.PENDING);
        appointment.setRefundStatus(Appointment.RefundStatus.NOT_APPLICABLE);
        appointment.setPaymentMethod(null);
        appointment.setPreferredDate(LocalDate.now().plusDays(30));

        service.cancelAppointment(1L);

        assertEquals(Appointment.RefundStatus.NOT_APPLICABLE, appointment.getRefundStatus());
    }

    // ---- Reviving the repair -----------------------------------------------------------------------------

    @Test
    void revivingAnExpiredBookingReopensItsClosedRepairAndMovesItsDateToTheNewSlot() {
        LocalDate newDate = LocalDate.now().plusDays(5);

        assertEquals(RescheduleResult.DONE, service.rescheduleAsAdmin(1L, newDate, LocalTime.of(10, 0)));

        assertEquals(Appointment.Status.PENDING, appointment.getStatus());
        assertEquals(Appointment.RefundStatus.NOT_REFUNDABLE, appointment.getRefundStatus());
        assertEquals(Order.PaymentMethod.GCASH, appointment.getPaymentMethod());
        assertEquals(RepairRecord.RepairStatus.PENDING, repair.getStatus());
        assertEquals(dateOf(newDate, LocalTime.of(10, 0)), repair.getRepairDate());
        verify(repairRepo).save(repair);
        // PENDING booking, PENDING repair: hidden from the customer and the admin alike until confirmed.
        assertFalse(repair.isVisibleToCustomer());
        assertFalse(repair.isVisibleToAdmin());
    }

    @Test
    void aClosedRepairThatHasACostIsNeverReopenedOrChanged() {
        repair.setCost(1500); // the diagnostic fee an admin recorded
        Date before = repair.getRepairDate();

        service.rescheduleAsAdmin(1L, LocalDate.now().plusDays(5), LocalTime.of(10, 0));

        assertEquals(RepairRecord.RepairStatus.CANCELLED, repair.getStatus());
        assertEquals(before, repair.getRepairDate());
        verify(repairRepo, never()).save(any());
    }

    @Test
    void aRepairAnAdminHasSinceMovedOnIsNeverOverwritten() {
        Date before = repair.getRepairDate();
        for (RepairRecord.RepairStatus status : List.of(RepairRecord.RepairStatus.IN_PROGRESS,
                RepairRecord.RepairStatus.COMPLETED, RepairRecord.RepairStatus.RELEASED)) {
            repair.setStatus(status);

            service.rescheduleAsAdmin(1L, LocalDate.now().plusDays(5), LocalTime.of(10, 0));
            appointment.setStatus(Appointment.Status.EXPIRED);

            assertEquals(status, repair.getStatus());
            assertEquals(before, repair.getRepairDate(), status.name());
        }
        verify(repairRepo, never()).save(any());
    }

    @Test
    void aClosedRepairIsOnlyReopenedWhenTheBookingWasExpired() {
        // A booking that was never expired (here: PENDING) whose repair an admin cancelled by hand.
        appointment.setStatus(Appointment.Status.PENDING);
        appointment.setPreferredDate(LocalDate.now().plusDays(30));

        service.rescheduleAsAdmin(1L, LocalDate.now().plusDays(40), LocalTime.of(10, 0));

        assertEquals(RepairRecord.RepairStatus.CANCELLED, repair.getStatus());
        verify(repairRepo, never()).save(any());
    }

    // ---- The repair's date follows every reschedule ------------------------------------------------------

    @Test
    void anOrdinaryAdminRescheduleMovesAPendingRepairsDateToo() {
        appointment.setStatus(Appointment.Status.CONFIRMED);
        appointment.setPreferredDate(LocalDate.now().plusDays(10));
        repair.setStatus(RepairRecord.RepairStatus.PENDING);
        LocalDate newDate = LocalDate.now().plusDays(12);

        service.rescheduleAsAdmin(1L, newDate, LocalTime.of(9, 15));

        assertEquals(RepairRecord.RepairStatus.PENDING, repair.getStatus());
        assertEquals(dateOf(newDate, LocalTime.of(9, 15)), repair.getRepairDate());
        verify(repairRepo).save(repair);
    }

    @Test
    void aCustomersRescheduleMovesItsRepairDateToo() {
        appointment.setStatus(Appointment.Status.CONFIRMED);
        appointment.setPreferredDate(LocalDate.now().plusDays(10));
        repair.setStatus(RepairRecord.RepairStatus.PENDING);
        LocalDate newDate = LocalDate.now().plusDays(14);

        assertEquals(RescheduleResult.DONE, service.rescheduleAsCustomer(1L, OWNER, newDate, LocalTime.of(11, 0)));

        assertEquals(dateOf(newDate, LocalTime.of(11, 0)), repair.getRepairDate());
    }

    @Test
    void aRefusedRescheduleLeavesTheRepairDateAlone() {
        appointment.setStatus(Appointment.Status.CONFIRMED);
        repair.setStatus(RepairRecord.RepairStatus.PENDING);
        Date before = repair.getRepairDate();

        assertEquals(RescheduleResult.DATE_PASSED,
                service.rescheduleAsAdmin(1L, LocalDate.now().minusDays(1), LocalTime.of(10, 0)));

        assertEquals(before, repair.getRepairDate());
        verify(repairRepo, never()).save(any());
    }

    // ---- The missed sentence only mentions a fee that exists ---------------------------------------------

    @Test
    void theMissedSentenceKeepsTheAgreedWordingWhenAPaymentExists() {
        appointment.setPreferredDate(LocalDate.of(2026, 10, 3));

        assertEquals("You missed your appointment on Oct 03, 2026 at 02:30 PM. Your reservation fee isn't "
                + "refunded — message the shop and we'll rebook it for you.", appointment.getMissedMessage());
    }

    @Test
    void theMissedSentenceLeavesOutTheFeeWhenThereIsNoPaymentOnRecord() {
        appointment.setPreferredDate(LocalDate.of(2026, 10, 3));
        appointment.setPaymentMethod(null);

        assertEquals("You missed your appointment on Oct 03, 2026 at 02:30 PM. "
                + "Message the shop and we'll rebook it for you.", appointment.getMissedMessage());
    }

    @Test
    void theExpiryNoticeForAnUnpaidBookingIsTheShortSentence() {
        appointment.setStatus(Appointment.Status.PENDING);
        appointment.setRefundStatus(Appointment.RefundStatus.NOT_APPLICABLE);
        appointment.setPaymentMethod(null);
        LocalDateTime now = LocalDateTime.of(2026, 12, 18, 12, 0);
        appointment.setPreferredDate(now.toLocalDate().minusDays(3));
        when(appointmentRepo.findByStatusAndPreferredDateLessThanEqual(Appointment.Status.PENDING, now.toLocalDate()))
                .thenReturn(List.of(appointment));
        AppointmentExpiryService expiry = new AppointmentExpiryService(appointmentRepo, repairs,
                new NotificationService(notificationRepo));

        expiry.expireMissedAppointments(now);

        ArgumentCaptor<Notification> sent = ArgumentCaptor.forClass(Notification.class);
        verify(notificationRepo).save(sent.capture());
        assertFalse(sent.getValue().getMessage().contains("reservation fee"), sent.getValue().getMessage());
        assertTrue(sent.getValue().getMessage().endsWith("Message the shop and we'll rebook it for you."),
                sent.getValue().getMessage());
    }
}
