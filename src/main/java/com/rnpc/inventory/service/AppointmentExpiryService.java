package com.rnpc.inventory.service;

import com.rnpc.inventory.entity.Appointment;
import com.rnpc.inventory.entity.Notification;
import com.rnpc.inventory.repository.AppointmentRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;

/**
 * Turns a PENDING appointment whose slot has passed into EXPIRED (appointments batch, step 4).
 *
 * <p>For each one it sets the status, keeps the reservation fee (refund status NOT_REFUNDABLE where a
 * payment was made), sends the customer the missed-appointment notice, and closes the repair the booking
 * created (see RepairRecordService.closeForAppointment). The whole run is one transaction, so a failure
 * leaves every booking exactly as it was.
 *
 * <p><b>Nothing calls this yet.</b> The daily job and the startup run are step 6. Only PENDING bookings
 * are touched: a CONFIRMED booking in the past is left as it is, and the exact slot time is the cutoff,
 * with no grace period.
 */
@Service
public class AppointmentExpiryService {

    private static final Logger log = LoggerFactory.getLogger(AppointmentExpiryService.class);

    private final AppointmentRepository appointments;
    private final RepairRecordService repairs;
    private final NotificationService notifications;

    @Autowired
    public AppointmentExpiryService(AppointmentRepository appointments, RepairRecordService repairs,
                                    NotificationService notifications) {
        this.appointments = appointments;
        this.repairs = repairs;
        this.notifications = notifications;
    }

    /** Expires every PENDING booking whose slot has passed as of now. Returns how many it expired. */
    @Transactional
    public int expireMissedAppointments() {
        return expireMissedAppointments(LocalDateTime.now());
    }

    /** As above, as of the given moment (a slot at or before it has passed). */
    @Transactional
    public int expireMissedAppointments(LocalDateTime now) {
        int expired = 0;
        for (Appointment appointment : appointments
                .findByStatusAndPreferredDateLessThanEqual(Appointment.Status.PENDING, now.toLocalDate())) {
            if (appointment.getPreferredDate() == null || appointment.getPreferredTime() == null) {
                continue;
            }
            if (LocalDateTime.of(appointment.getPreferredDate(), appointment.getPreferredTime()).isAfter(now)) {
                continue; // today, but the slot is still to come
            }
            expire(appointment);
            expired++;
        }
        if (expired > 0) {
            log.info("Expired {} missed appointment(s).", expired);
        }
        return expired;
    }

    private void expire(Appointment appointment) {
        appointment.setStatus(Appointment.Status.EXPIRED);
        // The fee is kept. A PENDING booking is only ever NOT_APPLICABLE here; any other refund state is
        // left exactly as it is rather than overwritten.
        if (appointment.getPaymentMethod() != null
                && appointment.getRefundStatus() == Appointment.RefundStatus.NOT_APPLICABLE) {
            appointment.setRefundStatus(Appointment.RefundStatus.NOT_REFUNDABLE);
        }
        appointments.save(appointment);
        repairs.closeForAppointment(appointment);
        // A guest or walk-in with no linked sign-in account has nobody to deliver it to: the call is a no-op.
        notifications.notifyCustomer(appointment.getClient().getUser(), appointment.getMissedMessage(),
                Notification.EntityType.APPOINTMENT, appointment.getAppointmentId());
    }
}
