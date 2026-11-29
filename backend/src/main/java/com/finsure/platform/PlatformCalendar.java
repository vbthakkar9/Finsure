package com.finsure.platform;

import com.finsure.configuration.ConfigChain;
import com.finsure.configuration.ConfigurationService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;

/**
 * Subscription periods are entered as calendar days in the platform time zone
 * ({@code general.timezone} at PLATFORM level). A period starts at the beginning of its first day
 * and ends at the beginning of the day after its last day (the end date is inclusive).
 */
@Component
@RequiredArgsConstructor
public class PlatformCalendar {

    private final ConfigurationService configurationService;

    public ZoneId zone() {
        try {
            return ZoneId.of(configurationService.getString("general.timezone", ConfigChain.PLATFORM));
        } catch (RuntimeException e) {
            return ZoneId.of("Asia/Kolkata");
        }
    }

    public Instant startOf(LocalDate day) {
        return day.atStartOfDay(zone()).toInstant();
    }

    /** Exclusive end instant of a period whose last day is {@code lastDay}. */
    public Instant endAfter(LocalDate lastDay) {
        return lastDay.plusDays(1).atStartOfDay(zone()).toInstant();
    }

    public LocalDate today() {
        return LocalDate.now(zone());
    }

    /** Whole days from now until the instant (0 when it is today or past). */
    public long daysUntil(Instant instant) {
        long seconds = Duration.between(Instant.now(), instant).getSeconds();
        return seconds <= 0 ? 0 : (seconds + 86_399) / 86_400;
    }
}
