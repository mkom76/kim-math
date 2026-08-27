package com.example.service.kakao;

import com.example.config.StudentSignupProperties;
import com.example.dto.AuthResponse;
import com.example.dto.StudentKakaoSignupRequest;
import com.example.entity.*;
import com.example.repository.*;
import com.example.service.AuthSessionService;
import com.example.service.LoginSecurityService;
import com.example.service.PinCredentialService;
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

    private StudentKakaoSignupService service;

    @BeforeEach
    void setUp() {
        StudentSignupProperties properties = new StudentSignupProperties();
        service = new StudentKakaoSignupService(kakaoAuthService, properties, studentRepository,
                consentRepository, accountRepository, identityRepository, personaRepository,
                pinCredentialService, new LoginSecurityService(), new AuthSessionService());
    }

    @Test
    void createsAccountConsentAndStudentSession() {
        MockHttpServletRequest http = new MockHttpServletRequest();
        http.getSession();
        http.addHeader("User-Agent", "test-browser");
        Student student = Student.builder().id(4L).name("학생").grade("고1").school("학교")
                .status(StudentStatus.PENDING_CONSENT).failedLoginCount(0).build();
        when(kakaoAuthService.requirePendingStudentSubject(any())).thenReturn("kakao-subject");
        when(studentRepository.findById(4L)).thenReturn(Optional.of(student));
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
                        && consent.getConsentVersion().equals("student-v1")
                        && consent.getSignerType().equals("STUDENT")
                        && consent.getConsentMethod().equals("KAKAO_SELF_SIGNUP")
                        && consent.getMinimumAgeConfirmed().equals(15)
                        && consent.getConsentedAt() != null));
        verify(kakaoAuthService).clearPendingStudentSignup(any());
    }

    @Test
    void rejectsInvalidStudentCredentialBeforeCreatingAccount() {
        MockHttpServletRequest http = new MockHttpServletRequest();
        http.getSession();
        Student student = Student.builder().id(4L).status(StudentStatus.ACTIVE).failedLoginCount(0).build();
        when(kakaoAuthService.requirePendingStudentSubject(any())).thenReturn("kakao-subject");
        when(studentRepository.findById(4L)).thenReturn(Optional.of(student));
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

    private StudentKakaoSignupRequest request(boolean age, boolean consent) {
        return new StudentKakaoSignupRequest(4L, "1234", "student-v1", age, consent);
    }
}
