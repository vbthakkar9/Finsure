package com.finsure.config;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * Scheduled jobs (subscription renewal reminders). Disable with
 * {@code finsure.scheduling.enabled=false}, e.g. on additional application nodes so that only one
 * node runs them (each reminder is also de-duplicated in the database).
 */
@Configuration
@EnableScheduling
@ConditionalOnProperty(name = "finsure.scheduling.enabled", havingValue = "true", matchIfMissing = true)
public class SchedulingConfig {
}
