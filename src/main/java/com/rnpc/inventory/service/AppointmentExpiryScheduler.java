package com.rnpc.inventory.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Runs {@link AppointmentExpiryService} (appointments batch, step 6): daily at 00:10 Manila time, and once
 * when the application has finished starting, so a machine that was off overnight catches up.
 *
 * <p>A run never throws. A failure (for example Railway's {@code status} column still being a three-value
 * ENUM) rolls that run back, is logged, and the application carries on - at startup it must never stop the
 * app from coming up. The next run simply tries again.
 *
 * <p>Set {@code app.appointment-expiry.enabled=false} to switch both runs off (the context test does).
 */
@Component
@ConditionalOnProperty(name = "app.appointment-expiry.enabled", havingValue = "true", matchIfMissing = true)
public class AppointmentExpiryScheduler {

    private static final Logger log = LoggerFactory.getLogger(AppointmentExpiryScheduler.class);

    private final AppointmentExpiryService expiry;

    @Autowired
    public AppointmentExpiryScheduler(AppointmentExpiryService expiry) {
        this.expiry = expiry;
    }

    /** Every day at 00:10 in Manila, whatever zone the host runs in. */
    @Scheduled(cron = "0 10 0 * * *", zone = "Asia/Manila")
    public void runDaily() {
        run("daily run");
    }

    /** Once, after startup and after the schema update, so bookings missed while the app was off are caught. */
    @EventListener(ApplicationReadyEvent.class)
    public void runOnStartup() {
        run("startup run");
    }

    private void run(String trigger) {
        try {
            int expired = expiry.expireMissedAppointments();
            if (expired > 0) {
                log.info("Appointment expiry ({}): expired {} missed appointment(s).", trigger, expired);
            } else {
                log.debug("Appointment expiry ({}): nothing to expire.", trigger);
            }
        } catch (Exception e) {
            log.error("Appointment expiry ({}) failed; no booking was changed. It will try again at the next run.",
                    trigger, e);
        }
    }
}
