package com.rnpc.inventory.service;

import com.rnpc.inventory.config.SchedulingConfig;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Appointments batch, step 6: the expiry job is switched on - daily at 00:10 Manila time and once at
 * startup - and a failing run is logged, never thrown. Context-free: the service is a mock and the
 * schedule is read off the annotations.
 */
class AppointmentExpirySchedulerTest {

    private final AppointmentExpiryService expiry = mock(AppointmentExpiryService.class);
    private final AppointmentExpiryScheduler scheduler = new AppointmentExpiryScheduler(expiry);

    @Test
    void schedulingIsSwitchedOn() {
        assertNotNull(SchedulingConfig.class.getAnnotation(EnableScheduling.class));
    }

    @Test
    void theDailyRunIsAt0010InManilaWhateverZoneTheHostUses() throws Exception {
        Scheduled scheduled = AppointmentExpiryScheduler.class.getMethod("runDaily").getAnnotation(Scheduled.class);

        assertNotNull(scheduled);
        assertEquals("0 10 0 * * *", scheduled.cron());
        assertEquals("Asia/Manila", scheduled.zone());
    }

    @Test
    void theStartupRunListensForApplicationReady() throws Exception {
        EventListener listener = AppointmentExpiryScheduler.class.getMethod("runOnStartup")
                .getAnnotation(EventListener.class);

        assertNotNull(listener);
        assertArrayEquals(new Class<?>[]{ApplicationReadyEvent.class}, listener.value());
    }

    @Test
    void bothRunsCallTheExpiryService() {
        when(expiry.expireMissedAppointments()).thenReturn(3, 0);

        scheduler.runOnStartup();
        scheduler.runDaily();

        verify(expiry, times(2)).expireMissedAppointments();
    }

    @Test
    void aFailingStartupRunNeverStopsTheApplicationStarting() {
        when(expiry.expireMissedAppointments()).thenThrow(new IllegalStateException("Data truncated for column 'status'"));

        assertDoesNotThrow(scheduler::runOnStartup);
        assertDoesNotThrow(scheduler::runDaily);
    }

    @Test
    void aFailedRunIsTriedAgainByTheNextOne() {
        when(expiry.expireMissedAppointments())
                .thenThrow(new IllegalStateException("db down"))
                .thenReturn(2);

        scheduler.runDaily();
        scheduler.runDaily();

        verify(expiry, times(2)).expireMissedAppointments();
    }

    @Test
    void theJobCanBeSwitchedOffByProperty() {
        ConditionalOnProperty condition = AppointmentExpiryScheduler.class.getAnnotation(ConditionalOnProperty.class);

        assertNotNull(condition);
        assertArrayEquals(new String[]{"app.appointment-expiry.enabled"}, condition.name());
        assertTrue(condition.matchIfMissing(), "on unless explicitly switched off");
    }
}
