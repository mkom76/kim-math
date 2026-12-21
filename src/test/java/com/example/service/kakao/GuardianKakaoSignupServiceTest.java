package com.example.service.kakao;

import com.example.config.GuardianSignupProperties;
import com.example.dto.AuthResponse;
import com.example.dto.GuardianSignupRequest;
import com.example.entity.*;
import com.example.repository.*;
import com.example.service.AuthSessionService;
import com.example.service.GuardianInvitationService;
import com.example.service.GuardianLifecycleService;
import com.example.service.StudentClassContextService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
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
    @Mock StudentClassContextService studentClassContextService;

    private GuardianKakaoSignupService service;
    @Mock KakaoUnlinkService kakaoUnlinkService;
    @Mock GuardianLifecycleService guardianLifecycleService;

    @BeforeEach
    void setUp() {
        service = new GuardianKakaoSignupService(kakaoAuthService, new GuardianSignupProperties(),
                invitationRepository, linkRepository, studentRepository, accountRepository,
                identityRepository, personaRepository, consentRepository,
                new AuthSessionService(studentClassContextService), kakaoUnlinkService, guardianLifecycleService);
    }

    @ParameterizedTest
    @ValueSource(strings = {"5678", "4321", "9999", "1111"})
    void invitationAndPhoneVerificationCreateReadOnlyLink(String last4) {
        MockHttpServletRequest http = new MockHttpServletRequest();
        http.getSession();
        String token = "invitation-token";
        GuardianInvitation invitation = GuardianInvitation.builder().id(1L).studentId(4L)
                .tokenHash(GuardianInvitationService.hash(token)).expiresAt(LocalDateTime.now().plusDays(1)).build();
        Student student = Student.builder().id(4L).name("학생").status(StudentStatus.ACTIVE).build();
        student.addInitialGuardian("대표", "010-1234-5678");
        for (String tail : new String[]{"4321", "9999", "1111"}) {
            student.getGuardianContacts().add(new GuardianContact(null, "추가", "010-5555-" + tail, false, false));
        }
        when(kakaoAuthService.requirePendingGuardianSignup(any()))
                .thenReturn(new KakaoAuthService.PendingGuardianSignup("subject", token));
        when(invitationRepository.findStudentIdByTokenHash(GuardianInvitationService.hash(token))).thenReturn(Optional.of(4L));
        when(studentRepository.findLockedById(4L)).thenReturn(Optional.of(student));
        when(invitationRepository.findByTokenHash(GuardianInvitationService.hash(token))).thenReturn(Optional.of(invitation));
        when(identityRepository.findByProviderAndProviderSubject(OAuthProvider.KAKAO, "subject")).thenReturn(Optional.empty());
        when(accountRepository.save(any(Account.class))).thenAnswer(invocationOnMock -> {
            Account account = invocationOnMock.getArgument(0); account.setId(9L); return account;
        });
        when(linkRepository.findLockedByGuardianAccountIdAndStudentId(9L, 4L)).thenReturn(Optional.empty());
        when(personaRepository.existsByAccount_IdAndPersona(9L, AccountPersona.GUARDIAN)).thenReturn(false);
        when(guardianLifecycleService.registerUse(any(Account.class), any())).thenReturn(
                GuardianAccountLifecycle.builder().id(19L).accountId(9L).build());

        AuthResponse response = service.signup(new GuardianSignupRequest(last4, "guardian-v1", true), http);

        assertThat(response.getName()).isEqualTo("보호자");
        assertThat(response.getRole()).isEqualTo("GUARDIAN");
        assertThat(http.getSession().getAttribute("userRole")).isEqualTo("GUARDIAN");
        assertThat(invitation.getUsedAt()).isNotNull();
        verify(linkRepository).save(argThat(link -> link.getStudentId().equals(4L)
                && link.getGuardianAccountId().equals(9L) && link.getStatus() == GuardianLinkStatus.ACTIVE));
        verify(consentRepository).save(argThat(consent -> consent.getPersona() == AccountPersona.GUARDIAN
                && consent.getConsentVersion().equals("guardian-v1")));
        var lockOrder = inOrder(invitationRepository, studentRepository);
        lockOrder.verify(invitationRepository).findStudentIdByTokenHash(GuardianInvitationService.hash(token));
        lockOrder.verify(studentRepository).findLockedById(4L);
        lockOrder.verify(invitationRepository).findByTokenHash(GuardianInvitationService.hash(token));
    }

    @Test
    void wrongPhoneDoesNotCreateAccountAndCountsFailure() {
        MockHttpServletRequest http = new MockHttpServletRequest();
        http.getSession();
        String token = "invitation-token";
        GuardianInvitation invitation = GuardianInvitation.builder().studentId(4L)
                .expiresAt(LocalDateTime.now().plusDays(1)).build();
        Student student = Student.builder().id(4L).build();
        student.addInitialGuardian("보호자", "010-1234-5678");
        when(kakaoAuthService.requirePendingGuardianSignup(any()))
                .thenReturn(new KakaoAuthService.PendingGuardianSignup("subject", token));
        when(invitationRepository.findStudentIdByTokenHash(GuardianInvitationService.hash(token))).thenReturn(Optional.of(4L));
        when(studentRepository.findLockedById(4L)).thenReturn(Optional.of(student));
        when(invitationRepository.findByTokenHash(GuardianInvitationService.hash(token))).thenReturn(Optional.of(invitation));

        assertThatThrownBy(() -> service.signup(new GuardianSignupRequest("0000", "guardian-v1", true), http))
                .isInstanceOf(KakaoAuthException.class).extracting("code").isEqualTo("GUARDIAN_PHONE_INVALID");
        verify(kakaoAuthService).recordGuardianSignupFailure(any());
        verifyNoInteractions(accountRepository);
    }

    @Test
    void existingGuardianReusesRelationshipButRecordsFreshVerificationAndConsent() {
        MockHttpServletRequest http = new MockHttpServletRequest();
        http.getSession();
        String token = "new-invitation";
        GuardianInvitation invitation = GuardianInvitation.builder().id(2L).studentId(4L)
                .expiresAt(LocalDateTime.now().plusDays(1)).build();
        Student student = Student.builder().id(4L).status(StudentStatus.ACTIVE).build();
        student.addInitialGuardian("보호자", "010-1234-5678");
        Account account = Account.builder().id(9L).build();
        OAuthIdentity identity = OAuthIdentity.builder().account(account).provider(OAuthProvider.KAKAO)
                .providerSubject("existing-subject").build();
        StudentGuardianLink existingLink = StudentGuardianLink.builder().id(3L).studentId(4L)
                .guardianAccountId(9L).status(GuardianLinkStatus.REVOKED).build();
        when(kakaoAuthService.requirePendingGuardianSignup(any()))
                .thenReturn(new KakaoAuthService.PendingGuardianSignup("existing-subject", token));
        when(invitationRepository.findStudentIdByTokenHash(GuardianInvitationService.hash(token))).thenReturn(Optional.of(4L));
        when(studentRepository.findLockedById(4L)).thenReturn(Optional.of(student));
        when(invitationRepository.findByTokenHash(GuardianInvitationService.hash(token))).thenReturn(Optional.of(invitation));
        when(identityRepository.findByProviderAndProviderSubject(OAuthProvider.KAKAO, "existing-subject"))
                .thenReturn(Optional.of(identity));
        when(accountRepository.findLockedById(9L)).thenReturn(Optional.of(account));
        when(linkRepository.findLockedByGuardianAccountIdAndStudentId(9L, 4L)).thenReturn(Optional.of(existingLink));
        when(personaRepository.existsByAccount_IdAndPersona(9L, AccountPersona.GUARDIAN)).thenReturn(true);
        when(guardianLifecycleService.registerUse(any(Account.class), any())).thenReturn(
                GuardianAccountLifecycle.builder().id(19L).accountId(9L).build());

        AuthResponse response = service.signup(new GuardianSignupRequest("5678", "guardian-v1", true), http);

        assertThat(response.getUserId()).isEqualTo(9L);
        assertThat(existingLink.getStatus()).isEqualTo(GuardianLinkStatus.ACTIVE);
        assertThat(existingLink.getVerifiedAt()).isNotNull();
        verify(linkRepository).save(existingLink);
        verify(consentRepository).save(argThat(consent -> consent.getAccountId().equals(9L)));
        verify(personaRepository, never()).save(any());
        assertThat(invitation.getUsedAt()).isNotNull();
    }

    @Test
    void deletedSourceInvitationCannotGrantAccessToMergedTarget() {
        MockHttpServletRequest http = new MockHttpServletRequest();
        http.getSession();
        when(kakaoAuthService.requirePendingGuardianSignup(any()))
                .thenReturn(new KakaoAuthService.PendingGuardianSignup("subject", "old-invite"));
        when(invitationRepository.findStudentIdByTokenHash(GuardianInvitationService.hash("old-invite")))
                .thenReturn(Optional.of(4L));
        when(studentRepository.findLockedById(4L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.signup(new GuardianSignupRequest("5678", "guardian-v1", true), http))
                .isInstanceOf(KakaoAuthException.class).extracting("code").isEqualTo("GUARDIAN_INVITATION_INVALID");
        verify(invitationRepository, never()).findByTokenHash(any());
        verifyNoInteractions(identityRepository, accountRepository, linkRepository, consentRepository);
    }

    @ParameterizedTest
    @EnumSource(value = StudentStatus.class, names = {"PENDING_CONSENT", "REVOKED"})
    void inactiveStudentCannotGrantGuardianAccess(StudentStatus status) {
        MockHttpServletRequest http = new MockHttpServletRequest();
        http.getSession();
        when(kakaoAuthService.requirePendingGuardianSignup(any()))
                .thenReturn(new KakaoAuthService.PendingGuardianSignup("subject", "invite"));
        when(invitationRepository.findStudentIdByTokenHash(GuardianInvitationService.hash("invite")))
                .thenReturn(Optional.of(4L));
        when(studentRepository.findLockedById(4L)).thenReturn(Optional.of(Student.builder().id(4L).status(status).build()));

        assertThatThrownBy(() -> service.signup(new GuardianSignupRequest("5678", "guardian-v1", true), http))
                .isInstanceOf(KakaoAuthException.class).extracting("code").isEqualTo("GUARDIAN_INVITATION_INVALID");
        verify(invitationRepository, never()).findByTokenHash(any());
        verifyNoInteractions(identityRepository, accountRepository, linkRepository, consentRepository);
    }

    @Test
    void revokedInvitationIsRevalidatedAfterStudentLock() {
        MockHttpServletRequest http = new MockHttpServletRequest();
        http.getSession();
        when(kakaoAuthService.requirePendingGuardianSignup(any()))
                .thenReturn(new KakaoAuthService.PendingGuardianSignup("subject", "invite"));
        when(invitationRepository.findStudentIdByTokenHash(GuardianInvitationService.hash("invite")))
                .thenReturn(Optional.of(4L));
        when(studentRepository.findLockedById(4L)).thenReturn(Optional.of(Student.builder().id(4L).build()));
        when(invitationRepository.findByTokenHash(GuardianInvitationService.hash("invite"))).thenReturn(Optional.of(
                GuardianInvitation.builder().studentId(4L).expiresAt(LocalDateTime.now().plusDays(1))
                        .revokedAt(LocalDateTime.now()).build()));

        assertThatThrownBy(() -> service.signup(new GuardianSignupRequest("5678", "guardian-v1", true), http))
                .isInstanceOf(KakaoAuthException.class).extracting("code").isEqualTo("GUARDIAN_INVITATION_INVALID");
        verifyNoInteractions(identityRepository, accountRepository, linkRepository, consentRepository);
    }

    @Test
    void invitationCannotBeRetargetedBetweenLookupAndStudentLock() {
        MockHttpServletRequest http = new MockHttpServletRequest();
        http.getSession();
        when(kakaoAuthService.requirePendingGuardianSignup(any()))
                .thenReturn(new KakaoAuthService.PendingGuardianSignup("subject", "invite"));
        when(invitationRepository.findStudentIdByTokenHash(GuardianInvitationService.hash("invite")))
                .thenReturn(Optional.of(4L));
        when(studentRepository.findLockedById(4L)).thenReturn(Optional.of(Student.builder().id(4L).build()));
        when(invitationRepository.findByTokenHash(GuardianInvitationService.hash("invite"))).thenReturn(Optional.of(
                GuardianInvitation.builder().studentId(8L).expiresAt(LocalDateTime.now().plusDays(1)).build()));

        assertThatThrownBy(() -> service.signup(new GuardianSignupRequest("5678", "guardian-v1", true), http))
                .isInstanceOf(KakaoAuthException.class).extracting("code").isEqualTo("GUARDIAN_INVITATION_INVALID");
        verifyNoInteractions(identityRepository, accountRepository, linkRepository, consentRepository);
    }

    @Test
    void usedInvitationCannotBeConsumedTwice() {
        MockHttpServletRequest http = new MockHttpServletRequest();
        http.getSession();
        when(kakaoAuthService.requirePendingGuardianSignup(any()))
                .thenReturn(new KakaoAuthService.PendingGuardianSignup("subject", "invite"));
        when(invitationRepository.findStudentIdByTokenHash(GuardianInvitationService.hash("invite")))
                .thenReturn(Optional.of(4L));
        when(studentRepository.findLockedById(4L)).thenReturn(Optional.of(Student.builder().id(4L).build()));
        when(invitationRepository.findByTokenHash(GuardianInvitationService.hash("invite"))).thenReturn(Optional.of(
                GuardianInvitation.builder().studentId(4L).expiresAt(LocalDateTime.now().plusDays(1))
                        .usedAt(LocalDateTime.now()).build()));

        assertThatThrownBy(() -> service.signup(new GuardianSignupRequest("5678", "guardian-v1", true), http))
                .isInstanceOf(KakaoAuthException.class).extracting("code").isEqualTo("GUARDIAN_INVITATION_INVALID");
        verifyNoInteractions(identityRepository, accountRepository, linkRepository, consentRepository);
    }
}
