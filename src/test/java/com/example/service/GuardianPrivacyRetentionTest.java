package com.example.service;

import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;

class GuardianPrivacyRetentionTest {
    @Test
    void a_guardian_without_any_disconnect_uses_the_guardian_specific_last_use() {
        LocalDateTime used = LocalDateTime.of(2020, 2, 29, 12, 0);

        assertThat(GuardianPrivacyService.retentionStartedAt(used, null)).isEqualTo(used);
        assertThat(GuardianPrivacyService.retentionStartedAt(used, null).plusYears(3))
                .isEqualTo(LocalDateTime.of(2023, 2, 28, 12, 0));
    }

    @Test
    void the_later_actual_event_starts_the_three_calendar_years() {
        LocalDateTime used = LocalDateTime.of(2024, 1, 2, 12, 0);
        LocalDateTime disconnected = LocalDateTime.of(2024, 2, 3, 13, 0);

        assertThat(GuardianPrivacyService.retentionStartedAt(used, disconnected)).isEqualTo(disconnected);
        assertThat(GuardianPrivacyService.retentionStartedAt(disconnected, used)).isEqualTo(disconnected);
        assertThat(GuardianPrivacyService.retentionStartedAt(used, used)).isEqualTo(used);
    }

    @Test
    void an_unknown_guardian_last_use_never_becomes_expired_from_another_timestamp() {
        assertThat(GuardianPrivacyService.retentionStartedAt(null, LocalDateTime.of(2000, 1, 1, 0, 0))).isNull();
        assertThat(GuardianPrivacyService.retentionStartedAt(null, null)).isNull();
    }
}
