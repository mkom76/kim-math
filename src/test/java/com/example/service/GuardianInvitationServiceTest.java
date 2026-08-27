package com.example.service;

import com.example.config.GuardianSignupProperties;
import com.example.config.KakaoAuthProperties;
import com.example.entity.GuardianInvitation;
import com.example.repository.GuardianInvitationRepository;
import com.example.repository.StudentGuardianLinkRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.web.MockHttpSession;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verify;

@ExtendWith(MockitoExtension.class)
class GuardianInvitationServiceTest {
    @Mock GuardianInvitationRepository repository;
    @Mock StudentGuardianLinkRepository linkRepository;

    @Test
    void storesOnlyHashOfOneTimeInvitation() {
        KakaoAuthProperties kakao = new KakaoAuthProperties();
        GuardianInvitationService service = new GuardianInvitationService(repository,
                new GuardianSignupProperties(), kakao, linkRepository);
        MockHttpSession session = new MockHttpSession();
        session.setAttribute("userRole", "STUDENT");
        session.setAttribute("userId", 4L);

        GuardianInvitationService.InvitationResponse response = service.create(session);

        String token = response.invitationUrl().substring(response.invitationUrl().indexOf('#') + 1);
        ArgumentCaptor<GuardianInvitation> captor = ArgumentCaptor.forClass(GuardianInvitation.class);
        verify(repository).save(captor.capture());
        assertThat(captor.getValue().getTokenHash()).isEqualTo(GuardianInvitationService.hash(token));
        assertThat(captor.getValue().getTokenHash()).doesNotContain(token);
        assertThat(response.invitationUrl()).contains("/guardian/join#");
        assertThat(captor.getValue().getExpiresAt()).isAfter(java.time.LocalDateTime.now().plusDays(6));
    }
}
