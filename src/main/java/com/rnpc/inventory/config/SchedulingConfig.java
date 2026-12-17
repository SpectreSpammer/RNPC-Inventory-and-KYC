package com.rnpc.inventory.config;

import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * Switches on {@code @Scheduled} methods. Today the only one is the appointment expiry job
 * ({@link com.rnpc.inventory.service.AppointmentExpiryScheduler}).
 */
@Configuration
@EnableScheduling
public class SchedulingConfig {
}
