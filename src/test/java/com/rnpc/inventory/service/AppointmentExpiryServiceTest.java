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
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Appointments batch, step 4: the expiry service, not yet scheduled by anything. Mocked repositories (the
 * real RepairRecordService and NotificationService run over them), no Spring context. "Now" is fixed so no
 * test depends on the time of day it runs.
 */
class AppointmentExpiryServiceTest {

    private static final LocalDateTime NOW = LocalDateTime.of(2026, 12, 18, 12, 0);

    private final AppointmentRepository appointmentRepo = mock(AppointmentRepository.class);
    private final RepairRecordRepository repairRepo = mock(RepairRecordRepository.class);
    private final NotificationRepository notificationRepo = mock(NotificationRepository.class);
    private final AppointmentExpiryService service = new AppointmentExpiryService(appointmentRepo,
            new RepairRecordService(repairRepo, mock(ClientRepository.class)),
            new NotificationService(notificationRepo));

    private User account;
    private Client client;

    @BeforeEach
    void setUp() {
        account = new User();
        account.setUsername("owner@example.com");
        client = new Client();
        client.setClientId(7L);
        client.setUser(account);
    }

    private Appointment booking(long id, LocalDate date, LocalTime time) {
        Appointment a = new Appointment();
        a.setAppointmentId(id);
        a.setClient(client);
        a.setStatus(Appointment.Status.PENDING);
        a.setPaymentMethod(Order.PaymentMethod.GCASH);
        a.setReferenceNumber("REF-" + id);
        a.setRefundStatus(Appointment.RefundStatus.NOT_APPLICABLE);
        a.setPreferredDate(date);
        a.setPreferredTime(time);
        return a;
    }

    private RepairRecord repairOf(Appointment a, long id, RepairRecord.RepairStatus status) {
        RepairRecord r = new RepairRecord();
        r.setRepairId(id);
        r.setClient(client);
        r.setAppointment(a);
        r.setStatus(status);
        return r;
    }

    private void due(Appointment... bookings) {
        when(appointmentRepo.findByStatusAndPreferredDateLessThanEqual(Appointment.Status.PENDING, NOW.toLocalDate()))
                .thenReturn(List.of(bookings));
    }

    // ---- What happens to a missed booking ----------------------------------------------------------------

    @Test
    void aMissedBookingBecomesExpiredAndItsFeeIsKept() {
        Appointment missed = booking(1L, LocalDate.of(2026, 12, 10), LocalTime.of(10, 0));
        due(missed);

        assertEquals(1, service.expireMissedAppointments(NOW));

        assertEquals(Appointment.Status.EXPIRED, missed.getStatus());
        assertEquals(Appointment.RefundStatus.NOT_REFUNDABLE, missed.getRefundStatus());
        verify(appointmentRepo).save(missed);
    }

    @Test
    void aMissedBookingWithNoPaymentStaysNotApplicable() {
        Appointment missed = booking(1L, LocalDate.of(2026, 12, 10), LocalTime.of(10, 0));
        missed.setPaymentMethod(null);
        due(missed);

        service.expireMissedAppointments(NOW);

        assertEquals(Appointment.Status.EXPIRED, missed.getStatus());
        assertEquals(Appointment.RefundStatus.NOT_APPLICABLE, missed.getRefundStatus());
    }

    @Test
    void aRefundStateOtherThanNotApplicableIsLeftAlone() {
        Appointment missed = booking(1L, LocalDate.of(2026, 12, 10), LocalTime.of(10, 0));
        missed.setRefundStatus(Appointment.RefundStatus.REFUNDED);
        due(missed);

        service.expireMissedAppointments(NOW);

        assertEquals(Appointment.RefundStatus.REFUNDED, missed.getRefundStatus());
    }

    @Test
    void theCustomerIsSentTheMissedNoticeWithTheAgreedWording() {
        Appointment missed = booking(4L, LocalDate.of(2026, 10, 3), LocalTime.of(14, 30));
        when(appointmentRepo.findByStatusAndPreferredDateLessThanEqual(Appointment.Status.PENDING, NOW.toLocalDate()))
                .thenReturn(List.of(missed));

        service.expireMissedAppointments(NOW);

        ArgumentCaptor<Notification> sent = ArgumentCaptor.forClass(Notification.class);
        verify(notificationRepo).save(sent.capture());
        Notification notice = sent.getValue();
        assertEquals("You missed your appointment on Oct 03, 2026 at 02:30 PM. Your reservation fee isn't "
                + "refunded — message the shop and we'll rebook it for you.", notice.getMessage());
        assertEquals(Notification.Audience.CUSTOMER, notice.getAudience());
        assertEquals(account, notice.getUser());
        assertEquals(Notification.EntityType.APPOINTMENT, notice.getEntityType());
        assertEquals(4L, notice.getEntityId());
    }

    @Test
    void aGuestBookingWithNoSignInAccountIsExpiredWithoutAnyNotification() {
        client.setUser(null);
        Appointment missed = booking(1L, LocalDate.of(2026, 12, 10), LocalTime.of(10, 0));
        due(missed);

        service.expireMissedAppointments(NOW);

        assertEquals(Appointment.Status.EXPIRED, missed.getStatus());
        verify(notificationRepo, never()).save(any());
    }

    // ---- Which bookings count as missed ------------------------------------------------------------------

    @Test
    void theExactSlotTimeIsTheCutoffWithNoGracePeriod() {
        Appointment atNow = booking(1L, NOW.toLocalDate(), NOW.toLocalTime());
        Appointment aMinuteAgo = booking(2L, NOW.toLocalDate(), NOW.toLocalTime().minusMinutes(1));
        Appointment aMinuteAhead = booking(3L, NOW.toLocalDate(), NOW.toLocalTime().plusMinutes(1));
        due(atNow, aMinuteAgo, aMinuteAhead);

        assertEquals(2, service.expireMissedAppointments(NOW));

        assertEquals(Appointment.Status.EXPIRED, atNow.getStatus());
        assertEquals(Appointment.Status.EXPIRED, aMinuteAgo.getStatus());
        assertEquals(Appointment.Status.PENDING, aMinuteAhead.getStatus());
        verify(appointmentRepo, never()).save(aMinuteAhead);
    }

    @Test
    void onlyPendingBookingsAreEverAsked() {
        service.expireMissedAppointments(NOW);

        // A CONFIRMED booking in the past is left alone because it is never even looked at.
        verify(appointmentRepo).findByStatusAndPreferredDateLessThanEqual(Appointment.Status.PENDING,
                NOW.toLocalDate());
        verify(appointmentRepo, never()).findAll();
    }

    @Test
    void nothingDueMeansNothingChanges() {
        due();

        assertEquals(0, service.expireMissedAppointments(NOW));
        verify(appointmentRepo, never()).save(any());
        verify(notificationRepo, never()).save(any());
    }

    @Test
    void theNoArgumentRunUsesTheCurrentTime() {
        Appointment longAgo = booking(1L, LocalDate.of(2020, 1, 1), LocalTime.of(9, 0));
        when(appointmentRepo.findByStatusAndPreferredDateLessThanEqual(any(), any())).thenReturn(List.of(longAgo));

        assertEquals(1, service.expireMissedAppointments());
        assertEquals(Appointment.Status.EXPIRED, longAgo.getStatus());
    }

    // ---- The repair the booking created ------------------------------------------------------------------

    @Test
    void aPendingRepairIsClosedWithItsBooking() {
        Appointment missed = booking(1L, LocalDate.of(2026, 12, 10), LocalTime.of(10, 0));
        RepairRecord repair = repairOf(missed, 30L, RepairRecord.RepairStatus.PENDING);
        due(missed);
        when(repairRepo.findByAppointment_AppointmentId(1L)).thenReturn(List.of(repair));

        service.expireMissedAppointments(NOW);

        assertEquals(RepairRecord.RepairStatus.CANCELLED, repair.getStatus());
        verify(repairRepo).save(repair);
        assertNull(repair.getRemarks(), "the closing never writes into the shop's remarks");
    }

    @Test
    void aRepairAlreadyInProgressOrFinishedIsNeverCancelledByAnExpiry() {
        Appointment missed = booking(1L, LocalDate.of(2026, 12, 10), LocalTime.of(10, 0));
        RepairRecord inProgress = repairOf(missed, 31L, RepairRecord.RepairStatus.IN_PROGRESS);
        RepairRecord completed = repairOf(missed, 32L, RepairRecord.RepairStatus.COMPLETED);
        due(missed);
        when(repairRepo.findByAppointment_AppointmentId(1L)).thenReturn(List.of(inProgress, completed));

        service.expireMissedAppointments(NOW);

        assertEquals(RepairRecord.RepairStatus.IN_PROGRESS, inProgress.getStatus());
        assertEquals(RepairRecord.RepairStatus.COMPLETED, completed.getStatus());
        verify(repairRepo, never()).save(any());
    }

    @Test
    void aBookingWithNoRepairIsStillExpired() {
        Appointment missed = booking(1L, LocalDate.of(2026, 12, 10), LocalTime.of(10, 0));
        due(missed);
        when(repairRepo.findByAppointment_AppointmentId(1L)).thenReturn(List.of());

        assertEquals(1, service.expireMissedAppointments(NOW));
        assertEquals(Appointment.Status.EXPIRED, missed.getStatus());
    }
}
