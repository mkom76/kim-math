package com.example.service.kakao;

import com.example.config.KakaoUnlinkProperties;
import com.example.entity.KakaoUnlinkJob;
import com.example.repository.KakaoUnlinkJobRepository;
import com.example.repository.OAuthIdentityRepository;
import com.example.service.AuthorizationService;
import com.example.service.GuardianPrivacyOperatorService;
import com.example.service.StudentPrivacyPurgeService;
import jakarta.persistence.LockModeType;
import org.junit.jupiter.api.Test;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.lang.reflect.Method;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

class KakaoUnlinkSerializationTest {
    @Test
    void signup_guard_uses_a_current_locking_read_even_when_an_earlier_snapshot_was_empty() {
        KakaoUnlinkJobRepository jobs = mock(KakaoUnlinkJobRepository.class);
        // Model the current-read result only. Snapshot reads are deliberately not stubbed.
        when(jobs.findLockedByProviderSubject("123456789")).thenReturn(Optional.of(
                KakaoUnlinkJob.builder().academyId(1L).providerSubject("123456789").build()));
        KakaoUnlinkService service = new KakaoUnlinkService(jobs, mock(OAuthIdentityRepository.class),
                new KakaoUnlinkProperties(), mock(KakaoUnlinkClient.class), mock(AuthorizationService.class),
                mock(GuardianPrivacyOperatorService.class));

        assertThatThrownBy(() -> service.assertNotPending("123456789"))
                .isInstanceOf(KakaoAuthException.class).extracting("code").isEqualTo("KAKAO_UNLINK_PENDING");
        verify(jobs).findLockedByProviderSubject("123456789");
        verifyNoMoreInteractions(jobs);
    }

    @Test
    void repository_guard_and_enclosing_mutations_keep_the_gap_lock_until_their_commit() throws Exception {
        Method lockingQuery = KakaoUnlinkJobRepository.class.getMethod("findLockedByProviderSubject", String.class);
        assertThat(lockingQuery.getAnnotation(Lock.class).value()).isEqualTo(LockModeType.PESSIMISTIC_WRITE);
        for (Class<?> type : new Class<?>[]{KakaoAuthService.class, StudentKakaoSignupService.class,
                GuardianKakaoSignupService.class, StudentPrivacyPurgeService.class, KakaoUnlinkService.class}) {
            String[] names = type == KakaoAuthService.class ? new String[]{"complete"}
                    : type == StudentPrivacyPurgeService.class ? new String[]{"purge"}
                    : type == KakaoUnlinkService.class ? new String[]{"assertNotPending", "retry"}
                    : new String[]{"signup"};
            for (String name : names) {
                Method method = java.util.Arrays.stream(type.getDeclaredMethods())
                        .filter(item -> item.getName().equals(name)).findFirst().orElseThrow();
                Transactional transaction = method.getAnnotation(Transactional.class);
                assertThat(transaction).as(type.getSimpleName() + "." + name).isNotNull();
                assertThat(transaction.readOnly()).isFalse();
                assertThat(transaction.propagation()).isEqualTo(Propagation.REQUIRED);
                assertThat(transaction.isolation()).isEqualTo(Isolation.REPEATABLE_READ);
            }
        }
    }
}
