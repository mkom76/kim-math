package com.example.service.kakao;

import com.example.config.GuardianSignupProperties;
import com.example.dto.AuthResponse;
import com.example.dto.GuardianSignupRequest;
import com.example.entity.*;
import com.example.repository.*;
import com.example.service.AuthSessionService;
import com.example.service.GuardianInvitationService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.web.MockHttpServletRequest;

import java.time.LocalDateTime;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class GuardianKakaoSignupServiceTest {
    @Mock KakaoAuthService kakaoAuthService;
    @Mock GuardianInvitationRepository invitationRepository;
    @Mock StudentGuardianLinkRepository linkRepository;
    @Mock StudentRepository studentRepository;
    @Mock AccountRepository accountRepository;
    @Mock OAuthIdentityRepository identityRepository;
    @Mock AccountPersonaGrantRepository personaRepository;
    @Mock AccountConsentRepository consentRepository;

    private GuardianKakaoSignupService service;

    @BeforeEach
    void setUp() {
        service = new GuardianKakaoSignupService(kakaoAuthService, new GuardianSignupProperties(),
                invitationRepository, linkRepository, studentRepository, accountRepository,
                identityRepository, personaRepository, consentRepository, new AuthSessionService());
    }

    @Test
    void invitationAndPhoneVerificationCreateReadOnlyLink() {
        MockHttpServletRequest http = new MockHttpServletRequest();
        http.getSession();
        String token = "invitation-token";
        GuardianInvitation invitation = GuardianInvitation.builder().id(1L).studentId(4L)
                .tokenHash(GuardianInvitationService.hash(token)).expiresAt(LocalDateTime.now().plusDays(1)).build();
        Student student = Student.builder().id(4L).name("학생").parentName("보호자")
                .parentPhone("010-1234-5678").status(StudentStatus.ACTIVE).build();
        when(kakaoAuthService.requirePendingGuardianSignup(any()))
                .thenReturn(new KakaoAuthService.PendingGuardianSignup("subject", token));
        when(invitationRepository.findByTokenHash(GuardianInvitationService.hash(token))).thenReturn(Optional.of(invitation));
        when(studentRepository.findById(4L)).thenReturn(Optional.of(student));
        when(identityRepository.findByProviderAndProviderSubject(OAuthProvider.KAKAO, "subject")).thenReturn(Optional.empty());
        when(accountRepository.save(any(Account.class))).thenAnswer(invocationOnMock -> {
            Account account = invocationOnMock.getArgument(0); account.setId(9L); return account;
        });
        when(linkRepository.findByGuardianAccountIdAndStudentId(9L, 4L)).thenReturn(Optional.empty());
        when(personaRepository.existsByAccount_IdAndPersona(9L, AccountPersona.GUARDIAN)).thenReturn(false);

        AuthResponse response = service.signup(new GuardianSignupRequest("5678", "guardian-v1", true), http);

        assertThat(response.getRole()).isEqualTo("GUARDIAN");
        assertThat(http.getSession().getAttribute("userRole")).isEqualTo("GUARDIAN");
        assertThat(invitation.getUsedAt()).isNotNull();
        verify(linkRepository).save(argThat(link -> link.getStudentId().equals(4L)
                && link.getGuardianAccountId().equals(9L) && link.getStatus() == GuardianLinkStatus.ACTIVE));
        verify(consentRepository).save(argThat(consent -> consent.getPersona() == AccountPersona.GUARDIAN
                && consent.getConsentVersion().equals("guardian-v1")));
    }

    @Test
    void wrongPhoneDoesNotCreateAccountAndCountsFailure() {
        MockHttpServletRequest http = new MockHttpServletRequest();
        http.getSession();
        String token = "invitation-token";
        GuardianInvitation invitation = GuardianInvitation.builder().studentId(4L)
                .expiresAt(LocalDateTime.now().plusDays(1)).build();
        Student student = Student.builder().id(4L).parentPhone("010-1234-5678").build();
        when(kakaoAuthService.requirePendingGuardianSignup(any()))
                .thenReturn(new KakaoAuthService.PendingGuardianSignup("subject", token));
        when(invitationRepository.findByTokenHash(GuardianInvitationService.hash(token))).thenReturn(Optional.of(invitation));
        when(studentRepository.findById(4L)).thenReturn(Optional.of(student));

        assertThatThrownBy(() -> service.signup(new GuardianSignupRequest("0000", "guardian-v1", true), http))
                .isInstanceOf(KakaoAuthException.class).extracting("code").isEqualTo("GUARDIAN_PHONE_INVALID");
        verify(kakaoAuthService).recordGuardianSignupFailure(any());
        verifyNoInteractions(accountRepository);
    }
}
