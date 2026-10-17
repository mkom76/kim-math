package com.example.service.kakao;

import com.example.config.StudentSignupProperties;
import com.example.dto.AuthResponse;
import com.example.dto.StudentKakaoSignupRequest;
import com.example.entity.*;
import com.example.repository.*;
import com.example.service.AuthSessionService;
import com.example.service.LoginSecurityService;
import com.example.service.PinCredentialService;
import com.example.service.StudentClassContextService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.web.MockHttpServletRequest;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class StudentKakaoSignupServiceTest {
    @Mock KakaoAuthService kakaoAuthService;
    @Mock StudentRepository studentRepository;
    @Mock StudentConsentRepository consentRepository;
    @Mock AccountRepository accountRepository;
    @Mock OAuthIdentityRepository identityRepository;
    @Mock AccountPersonaGrantRepository personaRepository;
    @Mock PinCredentialService pinCredentialService;
    @Mock StudentClassContextService studentClassContextService;
    @Mock KakaoUnlinkService kakaoUnlinkService;

    private StudentKakaoSignupService service;

    @BeforeEach
    void setUp() {
        StudentSignupProperties properties = new StudentSignupProperties();
        service = new StudentKakaoSignupService(kakaoAuthService, properties, studentRepository,
                consentRepository, accountRepository, identityRepository, personaRepository,
                pinCredentialService, new LoginSecurityService(), new AuthSessionService(studentClassContextService),
                kakaoUnlinkService);
    }

    @Test
    void createsAccountConsentAndStudentSession() {
        MockHttpServletRequest http = new MockHttpServletRequest();
        http.getSession();
        http.addHeader("User-Agent", "test-browser");
        Student student = Student.builder().id(4L).name("학생").grade("고1").school("학교")
                .status(StudentStatus.PENDING_CONSENT).failedLoginCount(0).build();
        when(kakaoAuthService.requirePendingStudentSubject(any())).thenReturn("kakao-subject");
        when(studentRepository.findLockedById(4L)).thenReturn(Optional.of(student));
        when(pinCredentialService.verifyStudentPin(student, "1234")).thenReturn(true);
        when(identityRepository.findByProviderAndProviderSubject(OAuthProvider.KAKAO, "kakao-subject"))
                .thenReturn(Optional.empty());
        when(accountRepository.save(any(Account.class))).thenAnswer(invocation -> {
            Account account = invocation.getArgument(0);
            account.setId(9L);
            return account;
        });
        when(studentRepository.findByAccountId(9L)).thenReturn(Optional.empty());
        when(personaRepository.existsByAccount_IdAndPersona(9L, AccountPersona.STUDENT)).thenReturn(false);

        AuthResponse response = service.signup(request(true, true), http);

        assertThat(response.getRole()).isEqualTo("STUDENT");
        assertThat(student.getAccountId()).isEqualTo(9L);
        assertThat(student.getStatus()).isEqualTo(StudentStatus.ACTIVE);
        assertThat(http.getSession().getAttribute("userId")).isEqualTo(4L);
        verify(consentRepository).save(argThat(consent ->
                consent.getStudentId().equals(4L)
                        && consent.getAccountId().equals(9L)
                        && consent.getConsentVersion().equals("student-v2")
                        && consent.getSignerType().equals("STUDENT")
                        && consent.getConsentMethod().equals("KAKAO_SELF_SIGNUP")
                        && consent.getMinimumAgeConfirmed().equals(15)
                        && consent.getConsentedAt() != null));
        verify(kakaoAuthService).clearPendingStudentSignup(any());
        verify(studentClassContextService).initialize(http.getSession(), 4L);
    }

    @Test
    void rejectsInvalidStudentCredentialBeforeCreatingAccount() {
        MockHttpServletRequest http = new MockHttpServletRequest();
        http.getSession();
        Student student = Student.builder().id(4L).status(StudentStatus.ACTIVE).failedLoginCount(0).build();
        when(kakaoAuthService.requirePendingStudentSubject(any())).thenReturn("kakao-subject");
        when(studentRepository.findLockedById(4L)).thenReturn(Optional.of(student));
        when(pinCredentialService.verifyStudentPin(student, "1234")).thenReturn(false);

        assertThatThrownBy(() -> service.signup(request(true, true), http))
                .isInstanceOf(KakaoAuthException.class)
                .extracting("code").isEqualTo("STUDENT_CREDENTIAL_INVALID");
        assertThat(student.getFailedLoginCount()).isEqualTo(1);
        verifyNoInteractions(accountRepository, consentRepository);
    }

    @Test
    void requiredConsentIsEnforcedInsideService() {
        MockHttpServletRequest http = new MockHttpServletRequest();
        http.getSession();
        when(kakaoAuthService.requirePendingStudentSubject(any())).thenReturn("kakao-subject");

        assertThatThrownBy(() -> service.signup(request(true, false), http))
                .isInstanceOf(KakaoAuthException.class)
                .extracting("code").isEqualTo("CONSENT_REQUIRED");
        verifyNoInteractions(studentRepository);
    }

    @Test
    void oldConsentVersionCannotAcceptTheNewRetentionPolicy() {
        MockHttpServletRequest http = new MockHttpServletRequest();
        http.getSession();
        when(kakaoAuthService.requirePendingStudentSubject(any())).thenReturn("kakao-subject");

        assertThat(service.status(http.getSession()).consentVersion()).isEqualTo("student-v2");
        assertThatThrownBy(() -> service.signup(
                new StudentKakaoSignupRequest(4L, "1234", "student-v1", true, true), http))
                .isInstanceOf(KakaoAuthException.class)
                .extracting("code").isEqualTo("CONSENT_VERSION_CHANGED");
        verifyNoInteractions(studentRepository, accountRepository, consentRepository);
    }

    @Test
    void deletedSourceIdCannotLinkToMergedStudentAutomatically() {
        MockHttpServletRequest http = new MockHttpServletRequest();
        http.getSession();
        when(kakaoAuthService.requirePendingStudentSubject(any())).thenReturn("kakao-subject");
        when(studentRepository.findLockedById(4L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.signup(request(true, true), http))
                .isInstanceOf(KakaoAuthException.class).extracting("code").isEqualTo("STUDENT_CREDENTIAL_INVALID");
        verifyNoInteractions(identityRepository, accountRepository, consentRepository, studentClassContextService);
        assertThat(http.getSession().getAttribute("userId")).isNull();
    }

    @Test
    void alreadyLinkedStudentCannotSilentlyAddAnotherKakaoIdentity() {
        MockHttpServletRequest http = new MockHttpServletRequest();
        http.getSession();
        Student student = Student.builder().id(4L).accountId(9L).status(StudentStatus.ACTIVE).build();
        when(kakaoAuthService.requirePendingStudentSubject(any())).thenReturn("other-kakao-subject");
        when(studentRepository.findLockedById(4L)).thenReturn(Optional.of(student));
        when(pinCredentialService.verifyStudentPin(student, "1234")).thenReturn(true);
        when(identityRepository.findByProviderAndProviderSubject(OAuthProvider.KAKAO, "other-kakao-subject"))
                .thenReturn(Optional.empty());
        when(identityRepository.findByAccount_IdAndProvider(9L, OAuthProvider.KAKAO))
                .thenReturn(Optional.of(OAuthIdentity.builder().providerSubject("original-subject").build()));

        assertThatThrownBy(() -> service.signup(request(true, true), http))
                .isInstanceOf(KakaoAuthException.class).extracting("code").isEqualTo("STUDENT_ALREADY_LINKED");
        verifyNoInteractions(accountRepository, consentRepository, studentClassContextService);
        verify(identityRepository, never()).save(any());
        assertThat(student.getAccountId()).isEqualTo(9L);
    }

    @Test
    void revokedStudentCannotReactivateThroughKakaoSignup() {
        MockHttpServletRequest http = new MockHttpServletRequest();
        http.getSession();
        Student student = Student.builder().id(4L).status(StudentStatus.REVOKED).build();
        when(kakaoAuthService.requirePendingStudentSubject(any())).thenReturn("kakao-subject");
        when(studentRepository.findLockedById(4L)).thenReturn(Optional.of(student));
        when(pinCredentialService.verifyStudentPin(student, "1234")).thenReturn(true);

        assertThatThrownBy(() -> service.signup(request(true, true), http))
                .isInstanceOf(KakaoAuthException.class).extracting("code").isEqualTo("STUDENT_REVOKED");
        verifyNoInteractions(identityRepository, accountRepository, consentRepository, studentClassContextService);
        assertThat(student.getStatus()).isEqualTo(StudentStatus.REVOKED);
    }

    @Test
    void disappearedLoginAccountCannotBeRecreatedByStaleKakaoIdentity() {
        MockHttpServletRequest http = new MockHttpServletRequest();
        http.getSession();
        Student student = Student.builder().id(4L).status(StudentStatus.ACTIVE).build();
        Account deleted = Account.builder().id(9L).build();
        when(kakaoAuthService.requirePendingStudentSubject(any())).thenReturn("existing-subject");
        when(studentRepository.findLockedById(4L)).thenReturn(Optional.of(student));
        when(pinCredentialService.verifyStudentPin(student, "1234")).thenReturn(true);
        when(identityRepository.findByProviderAndProviderSubject(OAuthProvider.KAKAO, "existing-subject"))
                .thenReturn(Optional.of(OAuthIdentity.builder().account(deleted).build()));
        when(accountRepository.findLockedById(9L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.signup(request(true, true), http))
                .isInstanceOf(KakaoAuthException.class).extracting("code").isEqualTo("ACCOUNT_NOT_FOUND");
        verify(accountRepository, never()).save(any());
        verifyNoInteractions(personaRepository, consentRepository, studentClassContextService);
        assertThat(student.getAccountId()).isNull();
    }

    private StudentKakaoSignupRequest request(boolean age, boolean consent) {
        return new StudentKakaoSignupRequest(4L, "1234", "student-v2", age, consent);
    }
}
