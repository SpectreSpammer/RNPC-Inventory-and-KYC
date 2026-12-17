package com.rnpc.inventory.service;

import com.rnpc.inventory.dto.CalendarDay;
import com.rnpc.inventory.entity.Appointment;
import com.rnpc.inventory.entity.Client;
import com.rnpc.inventory.entity.Order;
import com.rnpc.inventory.entity.User;
import com.rnpc.inventory.repository.AppointmentRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Appointments batch, step 1: EXPIRED is recognised everywhere, but nothing writes it yet. These tests
 * run the logic around it with a mocked repository and no Spring context: what the service refuses, what
 * stays allowed (the admin's reschedule), and the small rules in the entity, the calendar, the admin
 * dashboard and customer removal.
 */
class ExpiredAppointmentTest {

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

        // A booking that was missed: the slot is far in the future here on purpose, so that anything
        // refused is refused because it is EXPIRED, not because the slot is behind us.
        appointment = new Appointment();
        appointment.setAppointmentId(1L);
        appointment.setClient(client);
        appointment.setStatus(Appointment.Status.EXPIRED);
        appointment.setPaymentMethod(Order.PaymentMethod.GCASH);
        appointment.setReferenceNumber("REF-123");
        appointment.setRefundStatus(Appointment.RefundStatus.NOT_REFUNDABLE);
        appointment.setPreferredDate(LocalDate.now().plusDays(30));
        appointment.setPreferredTime(LocalTime.of(14, 30));
        when(repo.findById(1L)).thenReturn(Optional.of(appointment));
    }

    // ---- What the service refuses ------------------------------------------------------------------------

    @Test
    void confirmingAnExpiredAppointmentIsRefusedAndChangesNothing() {
        assertFalse(service.confirmAppointment(1L, "Test Admin-1"));

        assertEquals(Appointment.Status.EXPIRED, appointment.getStatus());
        assertNull(appointment.getVerifiedByEmployeeId());
        assertNull(appointment.getVerifiedAt());
        verify(repo, never()).save(any());
    }

    @Test
    void confirmingAPendingAppointmentStillWorks() {
        appointment.setStatus(Appointment.Status.PENDING);

        assertTrue(service.confirmAppointment(1L, "Test Admin-1"));

        assertEquals(Appointment.Status.CONFIRMED, appointment.getStatus());
        assertEquals("Test Admin-1", appointment.getVerifiedByEmployeeId());
        verify(repo).save(appointment);
    }

    @Test
    void cancellingAnExpiredAppointmentIsRefusedAndTheRefundIsNotRecalculated() {
        // Cancelled well over 5 hours out, a PENDING appointment would turn the refund to owed.
        assertFalse(service.cancelAppointment(1L));

        assertEquals(Appointment.Status.EXPIRED, appointment.getStatus());
        assertEquals(Appointment.RefundStatus.NOT_REFUNDABLE, appointment.getRefundStatus());
        verify(repo, never()).save(any());
    }

    @Test
    void cancellingAPendingAppointmentStillWorks() {
        appointment.setStatus(Appointment.Status.PENDING);
        appointment.setRefundStatus(Appointment.RefundStatus.NOT_APPLICABLE);

        assertTrue(service.cancelAppointment(1L));

        assertEquals(Appointment.Status.CANCELLED, appointment.getStatus());
        assertEquals(Appointment.RefundStatus.PENDING, appointment.getRefundStatus());
        verify(repo).save(appointment);
    }

    @Test
    void theCustomerCanNeitherCancelNorRescheduleAnExpiredAppointment() {
        service.cancelAppointmentAsCustomer(1L, OWNER);
        AppointmentService.RescheduleResult moved = service.rescheduleAsCustomer(1L, OWNER,
                LocalDate.now().plusDays(40), LocalTime.of(9, 0));

        assertEquals(AppointmentService.RescheduleResult.EXPIRED, moved);
        assertEquals(Appointment.Status.EXPIRED, appointment.getStatus());
        assertEquals(Appointment.RefundStatus.NOT_REFUNDABLE, appointment.getRefundStatus());
        verify(repo, never()).save(any());
    }

    // ---- What stays allowed ------------------------------------------------------------------------------

    @Test
    void anAdminCanRescheduleAnExpiredAppointmentAndItKeepsItsPaymentAndRefund() {
        LocalDate newDate = LocalDate.now().plusDays(5);

        assertEquals(AppointmentService.RescheduleResult.DONE,
                service.rescheduleAsAdmin(1L, newDate, LocalTime.of(10, 0)));

        assertEquals(Appointment.Status.PENDING, appointment.getStatus());
        assertEquals(newDate, appointment.getPreferredDate());
        assertEquals(LocalTime.of(10, 0), appointment.getPreferredTime());
        assertEquals(Order.PaymentMethod.GCASH, appointment.getPaymentMethod());
        assertEquals("REF-123", appointment.getReferenceNumber());
        assertEquals(Appointment.RefundStatus.NOT_REFUNDABLE, appointment.getRefundStatus());
        verify(repo).save(appointment);
    }

    // ---- The entity --------------------------------------------------------------------------------------

    @Test
    void anExpiredAppointmentIsNeverCancellableByTheCustomerWhateverTheSlot() {
        assertFalse(appointment.isCancellableByCustomer());

        appointment.setStatus(Appointment.Status.PENDING);
        assertTrue(appointment.isCancellableByCustomer());
    }

    @Test
    void aPastSlotIsReportedAsPassedAndAFutureOneIsNot() {
        appointment.setPreferredDate(LocalDate.now().minusDays(1));
        assertTrue(appointment.isSlotPassed());

        appointment.setPreferredDate(LocalDate.now().plusDays(1));
        assertFalse(appointment.isSlotPassed());

        LocalDateTime twoHoursAgo = LocalDateTime.now().minusHours(2);
        appointment.setPreferredDate(twoHoursAgo.toLocalDate());
        appointment.setPreferredTime(twoHoursAgo.toLocalTime());
        assertTrue(appointment.isSlotPassed());
    }

    @Test
    void theMissedMessageIsTheAgreedSentence() {
        appointment.setPreferredDate(LocalDate.of(2026, 10, 3));
        appointment.setPreferredTime(LocalTime.of(14, 30));

        assertEquals("You missed your appointment on Oct 03, 2026 at 02:30 PM. Your reservation fee isn't "
                + "refunded — message the shop and we'll rebook it for you.", appointment.getMissedMessage());
    }

    // ---- The calendar and the admin dashboard ------------------------------------------------------------

    @Test
    void anExpiredAppointmentDoesNotMakeADayBusy() {
        CalendarDay onlyExpired = new CalendarDay(LocalDate.now(), true, false, List.of(appointment));
        assertFalse(onlyExpired.isBusy());

        Appointment pending = new Appointment();
        pending.setStatus(Appointment.Status.PENDING);
        CalendarDay mixed = new CalendarDay(LocalDate.now(), true, false, List.of(appointment, pending));
        assertTrue(mixed.isBusy());
    }

    @Test
    void anExpiredAppointmentTodayIsNotCountedAsAnAppointmentToday() {
        appointment.setPreferredDate(LocalDate.now());
        appointment.setPreferredTime(LocalTime.of(0, 1));
        Appointment pending = new Appointment();
        pending.setAppointmentId(2L);
        pending.setStatus(Appointment.Status.PENDING);
        pending.setPreferredDate(LocalDate.now());
        pending.setPreferredTime(LocalTime.of(23, 58));

        AppointmentService appointments = mock(AppointmentService.class);
        when(appointments.getAllAppointments()).thenReturn(List.of(appointment, pending));
        AdminDashboardService dashboard = new AdminDashboardService(mock(OrderService.class), appointments,
                mock(RepairRecordService.class), mock(CpuPartsService.class), mock(GpuPartsService.class),
                mock(MotherboardPartsService.class), mock(RamPartsService.class),
                mock(StoragePartsService.class), mock(PsuPartsService.class), mock(CasePartsService.class),
                mock(CoolerPartsService.class), mock(LaptopPartsService.class), mock(CellphonePartsService.class));

        Map<String, Object> model = dashboard.load(LocalDateTime.now(), 7);

        assertEquals(1L, model.get("appointmentsToday"));
    }

    // ---- Removing a customer: the rules are untouched ----------------------------------------------------

    @Test
    void anExpiredBookingWhoseFeeIsKeptIsASaleSoTheClientIsArchivedNotDeleted() {
        assertTrue(ClientService.isSale(appointment));

        ClientService.RemovalPlan plan = ClientService.RemovalPlan.of(List.of(), List.of(), List.of(appointment));

        assertEquals(List.of(appointment), plan.keepAppointments);
        assertTrue(plan.deleteAppointments.isEmpty());
        assertTrue(plan.hasSales());
    }

    @Test
    void anExpiredBookingWithNoPaymentOnRecordIsNotASale() {
        appointment.setPaymentMethod(null);
        appointment.setRefundStatus(Appointment.RefundStatus.NOT_APPLICABLE);

        assertFalse(ClientService.isSale(appointment));
    }
}
