package com.example.service;

import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;

class StudentPrivacyPurgeServiceTest {
    @Test
    void expiration_includes_exact_calendar_year_boundary_but_not_one_nanosecond_earlier() {
        LocalDateTime withdrawnAt = LocalDateTime.of(2023, 10, 10, 12, 30);
        LocalDateTime deadline = LocalDateTime.of(2026, 10, 10, 12, 30);
        assertThat(StudentPrivacyPurgeService.retentionExpired(withdrawnAt, deadline)).isTrue();
        assertThat(StudentPrivacyPurgeService.retentionExpired(withdrawnAt, deadline.minusNanos(1))).isFalse();
        assertThat(StudentPrivacyPurgeService.retentionExpired(null, deadline)).isFalse();
    }

    @Test
    void three_calendar_years_clamp_a_leap_day_to_february_28() {
        LocalDateTime withdrawnAt = LocalDateTime.of(2020, 2, 29, 9, 0);
        assertThat(StudentPrivacyPurgeService.retentionExpired(withdrawnAt,
                LocalDateTime.of(2023, 2, 28, 9, 0))).isTrue();
        assertThat(StudentPrivacyPurgeService.retentionExpired(withdrawnAt,
                LocalDateTime.of(2023, 2, 28, 8, 59, 59))).isFalse();
    }
}
