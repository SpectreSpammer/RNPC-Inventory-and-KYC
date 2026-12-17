package com.rnpc.inventory.service;

import com.rnpc.inventory.entity.Appointment;
import com.rnpc.inventory.entity.Client;
import com.rnpc.inventory.entity.Order;
import com.rnpc.inventory.entity.RepairRecord;
import com.rnpc.inventory.entity.User;
import com.rnpc.inventory.repository.AppointmentRepository;
import com.rnpc.inventory.repository.ClientRepository;
import com.rnpc.inventory.repository.RepairRecordRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Appointments batch, step 4: cancelling a booking also closes the repair it created, but only while that
 * repair is still PENDING. The real AppointmentService and RepairRecordService run over mocked repositories.
 */
class AppointmentRepairClosingTest {

    private static final String OWNER = "owner@example.com";

    private final AppointmentRepository appointmentRepo = mock(AppointmentRepository.class);
    private final RepairRecordRepository repairRepo = mock(RepairRecordRepository.class);
    private final RepairRecordService repairs = new RepairRecordService(repairRepo, mock(ClientRepository.class));
    private final AppointmentService service = new AppointmentService(appointmentRepo, repairs);

    private Appointment appointment;
    private RepairRecord repair;

    @BeforeEach
    void setUp() {
        User account = new User();
        account.setUsername(OWNER);
        Client client = new Client();
        client.setClientId(7L);
        client.setUser(account);

        appointment = new Appointment();
        appointment.setAppointmentId(1L);
        appointment.setClient(client);
        appointment.setStatus(Appointment.Status.PENDING);
        appointment.setPaymentMethod(Order.PaymentMethod.GCASH);
        appointment.setRefundStatus(Appointment.RefundStatus.NOT_APPLICABLE);
        appointment.setPreferredDate(LocalDate.now().plusDays(10));
        appointment.setPreferredTime(LocalTime.of(14, 30));
        when(appointmentRepo.findById(1L)).thenReturn(Optional.of(appointment));

        repair = new RepairRecord();
        repair.setRepairId(30L);
        repair.setClient(client);
        repair.setAppointment(appointment);
        repair.setStatus(RepairRecord.RepairStatus.PENDING);
        when(repairRepo.findByAppointment_AppointmentId(1L)).thenReturn(List.of(repair));
    }

    // ---- The closing rule itself -------------------------------------------------------------------------

    @Test
    void closingCancelsOnlyThePendingRepairsAndSaysHowManyItClosed() {
        RepairRecord inProgress = new RepairRecord();
        inProgress.setStatus(RepairRecord.RepairStatus.IN_PROGRESS);
        RepairRecord released = new RepairRecord();
        released.setStatus(RepairRecord.RepairStatus.RELEASED);
        when(repairRepo.findByAppointment_AppointmentId(1L)).thenReturn(List.of(repair, inProgress, released));

        assertEquals(1, repairs.closeForAppointment(appointment));

        assertEquals(RepairRecord.RepairStatus.CANCELLED, repair.getStatus());
        assertEquals(RepairRecord.RepairStatus.IN_PROGRESS, inProgress.getStatus());
        assertEquals(RepairRecord.RepairStatus.RELEASED, released.getStatus());
        verify(repairRepo).save(repair);
        verify(repairRepo, never()).save(inProgress);
        verify(repairRepo, never()).save(released);
    }

    @Test
    void closingIsRepeatableBecauseACancelledRepairIsNotPendingAnyMore() {
        repairs.closeForAppointment(appointment);

        assertEquals(0, repairs.closeForAppointment(appointment));
    }

    // ---- Cancelling a booking ----------------------------------------------------------------------------

    @Test
    void anAdminCancelClosesAPendingRepair() {
        assertEquals(true, service.cancelAppointment(1L));

        assertEquals(Appointment.Status.CANCELLED, appointment.getStatus());
        assertEquals(RepairRecord.RepairStatus.CANCELLED, repair.getStatus());
        verify(repairRepo).save(repair);
    }

    @Test
    void anAdminCancelLeavesARepairThatIsInProgress() {
        repair.setStatus(RepairRecord.RepairStatus.IN_PROGRESS);

        service.cancelAppointment(1L);

        assertEquals(Appointment.Status.CANCELLED, appointment.getStatus());
        assertEquals(RepairRecord.RepairStatus.IN_PROGRESS, repair.getStatus());
        verify(repairRepo, never()).save(any());
    }

    @Test
    void aCustomerCancelClosesAPendingRepair() {
        service.cancelAppointmentAsCustomer(1L, OWNER);

        assertEquals(Appointment.Status.CANCELLED, appointment.getStatus());
        assertEquals(RepairRecord.RepairStatus.CANCELLED, repair.getStatus());
    }

    @Test
    void aCustomerCancelThatIsRefusedLeavesTheRepairAlone() {
        // Inside the 12-hour cutoff the customer's cancel does nothing at all.
        LocalDateTime soon = LocalDateTime.now().plusHours(2);
        appointment.setPreferredDate(soon.toLocalDate());
        appointment.setPreferredTime(soon.toLocalTime());

        service.cancelAppointmentAsCustomer(1L, OWNER);

        assertEquals(Appointment.Status.PENDING, appointment.getStatus());
        assertEquals(RepairRecord.RepairStatus.PENDING, repair.getStatus());
        verify(repairRepo, never()).save(any());
    }

    @Test
    void cancellingAnExpiredBookingIsRefusedAndTouchesNoRepair() {
        appointment.setStatus(Appointment.Status.EXPIRED);

        assertEquals(false, service.cancelAppointment(1L));

        assertEquals(RepairRecord.RepairStatus.PENDING, repair.getStatus());
        verify(repairRepo, never()).save(any());
    }

    @Test
    void cancellingAConfirmedBookingClosesItsPendingRepairToo() {
        appointment.setStatus(Appointment.Status.CONFIRMED);

        service.cancelAppointment(1L);

        assertEquals(RepairRecord.RepairStatus.CANCELLED, repair.getStatus());
    }
}
