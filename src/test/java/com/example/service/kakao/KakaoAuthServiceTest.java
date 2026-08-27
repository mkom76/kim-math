package com.example.service.kakao;

import com.example.config.KakaoAuthProperties;
import com.example.entity.*;
import com.example.repository.*;
import com.example.service.AuthSessionService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.util.UriComponentsBuilder;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class KakaoAuthServiceTest {
    @Mock KakaoTokenClient tokenClient;
    @Mock KakaoIdTokenVerifier idTokenVerifier;
    @Mock AccountRepository accountRepository;
    @Mock OAuthIdentityRepository identityRepository;
    @Mock AccountPersonaGrantRepository personaRepository;
    @Mock TeacherRepository teacherRepository;
    @Mock StudentRepository studentRepository;
    @Mock StudentGuardianLinkRepository guardianLinkRepository;
    @Mock TeacherAcademyRepository membershipRepository;

    private KakaoAuthService service;

    @BeforeEach
    void setUp() {
        KakaoAuthProperties properties = new KakaoAuthProperties();
        properties.setClientId("client-id");
        properties.setClientSecret("client-secret");
        service = new KakaoAuthService(properties, tokenClient, idTokenVerifier,
                accountRepository, identityRepository, personaRepository, teacherRepository,
                studentRepository, membershipRepository, guardianLinkRepository, new AuthSessionService());
    }

    @Test
    void linkedTeacherCanLogin() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        String state = query(service.startLogin(request), "state");
        Account account = Account.builder().id(7L).build();
        OAuthIdentity identity = OAuthIdentity.builder().id(8L).account(account)
                .provider(OAuthProvider.KAKAO).providerSubject("kakao-subject").build();
        Teacher teacher = Teacher.builder().id(3L).accountId(7L).name("김선생")
                .username("teacher").failedLoginCount(0).build();

        when(tokenClient.exchange("code")).thenReturn(new KakaoTokenResponse(null, null, null, null, "id-token"));
        when(idTokenVerifier.verifyAndGetSubject(eq("id-token"), any())).thenReturn("kakao-subject");
        when(identityRepository.findByProviderAndProviderSubject(OAuthProvider.KAKAO, "kakao-subject"))
                .thenReturn(Optional.of(identity));
        when(teacherRepository.findByAccountId(7L)).thenReturn(Optional.of(teacher));
        when(membershipRepository.findByTeacherId(3L)).thenReturn(List.of(TeacherAcademy.builder().id(1L).build()));

        String redirect = service.complete(request, "code", state);

        assertThat(redirect).isEqualTo("http://localhost:5173/");
        assertThat(request.getSession().getAttribute("userId")).isEqualTo(3L);
        assertThat(request.getSession().getAttribute("userRole")).isEqualTo("TEACHER");
        assertThat(account.getLastLoginAt()).isNotNull();
        assertThat(identity.getLastUsedAt()).isNotNull();
    }

    @Test
    void unlinkedKakaoLoginDoesNotCreateAnAccount() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        String state = query(service.startLogin(request), "state");
        when(tokenClient.exchange("code")).thenReturn(new KakaoTokenResponse(null, null, null, null, "id-token"));
        when(idTokenVerifier.verifyAndGetSubject(eq("id-token"), any())).thenReturn("new-subject");
        when(identityRepository.findByProviderAndProviderSubject(OAuthProvider.KAKAO, "new-subject"))
                .thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.complete(request, "code", state))
                .isInstanceOf(KakaoAuthException.class)
                .extracting("code").isEqualTo("KAKAO_NOT_LINKED");
        verifyNoInteractions(accountRepository);
    }

    @Test
    void unlinkedStudentContinuesToSignupWithoutCreatingAccount() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        String state = query(service.startLogin(request, "student"), "state");
        when(tokenClient.exchange("code")).thenReturn(new KakaoTokenResponse(null, null, null, null, "id-token"));
        when(idTokenVerifier.verifyAndGetSubject(eq("id-token"), any())).thenReturn("new-student-subject");
        when(identityRepository.findByProviderAndProviderSubject(OAuthProvider.KAKAO, "new-student-subject"))
                .thenReturn(Optional.empty());

        assertThat(service.complete(request, "code", state))
                .isEqualTo("http://localhost:5173/signup/student");
        assertThat(service.requirePendingStudentSubject(request.getSession()))
                .isEqualTo("new-student-subject");
        verifyNoInteractions(accountRepository);
    }

    @Test
    void linkedStudentCanLogin() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        String state = query(service.startLogin(request, "student"), "state");
        Account account = Account.builder().id(12L).build();
        OAuthIdentity identity = OAuthIdentity.builder().account(account).provider(OAuthProvider.KAKAO)
                .providerSubject("student-subject").build();
        Student student = Student.builder().id(5L).accountId(12L).name("학생")
                .grade("고1").school("학교").status(StudentStatus.ACTIVE).failedLoginCount(0).build();
        when(tokenClient.exchange("code")).thenReturn(new KakaoTokenResponse(null, null, null, null, "id-token"));
        when(idTokenVerifier.verifyAndGetSubject(eq("id-token"), any())).thenReturn("student-subject");
        when(identityRepository.findByProviderAndProviderSubject(OAuthProvider.KAKAO, "student-subject"))
                .thenReturn(Optional.of(identity));
        when(studentRepository.findByAccountId(12L)).thenReturn(Optional.of(student));

        assertThat(service.complete(request, "code", state))
                .isEqualTo("http://localhost:5173/student/dashboard");
        assertThat(request.getSession().getAttribute("userRole")).isEqualTo("STUDENT");
        assertThat(student.getLastLoginAt()).isNotNull();
    }

    @Test
    void unlinkedGuardianContinuesFromStudentInvitation() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        String state = query(service.startLogin(request, "guardian", "invite-token"), "state");
        when(tokenClient.exchange("code")).thenReturn(new KakaoTokenResponse(null, null, null, null, "id-token"));
        when(idTokenVerifier.verifyAndGetSubject(eq("id-token"), any())).thenReturn("guardian-subject");
        when(identityRepository.findByProviderAndProviderSubject(OAuthProvider.KAKAO, "guardian-subject"))
                .thenReturn(Optional.empty());

        assertThat(service.complete(request, "code", state))
                .isEqualTo("http://localhost:5173/signup/guardian");
        assertThat(service.requirePendingGuardianSignup(request.getSession()).invitation())
                .isEqualTo("invite-token");
    }

    @Test
    void linkedGuardianCanLoginReadOnlyPersona() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        String state = query(service.startLogin(request, "guardian"), "state");
        Account account = Account.builder().id(20L).build();
        OAuthIdentity identity = OAuthIdentity.builder().account(account).provider(OAuthProvider.KAKAO)
                .providerSubject("guardian-subject").build();
        when(tokenClient.exchange("code")).thenReturn(new KakaoTokenResponse(null, null, null, null, "id-token"));
        when(idTokenVerifier.verifyAndGetSubject(eq("id-token"), any())).thenReturn("guardian-subject");
        when(identityRepository.findByProviderAndProviderSubject(OAuthProvider.KAKAO, "guardian-subject"))
                .thenReturn(Optional.of(identity));
        when(personaRepository.existsByAccount_IdAndPersona(20L, AccountPersona.GUARDIAN)).thenReturn(true);
        when(guardianLinkRepository.findByGuardianAccountIdAndStatus(20L, GuardianLinkStatus.ACTIVE))
                .thenReturn(List.of());

        assertThat(service.complete(request, "code", state)).isEqualTo("http://localhost:5173/guardian");
        assertThat(request.getSession().getAttribute("userId")).isEqualTo(20L);
        assertThat(request.getSession().getAttribute("userRole")).isEqualTo("GUARDIAN");
    }

    @Test
    void loggedInTeacherCanLinkKakao() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.getSession().setAttribute("userId", 3L);
        request.getSession().setAttribute("userRole", "TEACHER");
        String state = query(service.startTeacherLink(request), "state");
        Teacher teacher = Teacher.builder().id(3L).name("김선생").username("teacher")
                .failedLoginCount(0).build();

        when(tokenClient.exchange("code")).thenReturn(new KakaoTokenResponse(null, null, null, null, "id-token"));
        when(idTokenVerifier.verifyAndGetSubject(eq("id-token"), any())).thenReturn("new-subject");
        when(teacherRepository.findById(3L)).thenReturn(Optional.of(teacher));
        when(identityRepository.findByProviderAndProviderSubject(OAuthProvider.KAKAO, "new-subject"))
                .thenReturn(Optional.empty());
        when(accountRepository.save(any(Account.class))).thenAnswer(invocation -> {
            Account account = invocation.getArgument(0);
            account.setId(11L);
            return account;
        });
        when(teacherRepository.findByAccountId(11L)).thenReturn(Optional.empty());
        when(personaRepository.existsByAccount_IdAndPersona(11L, AccountPersona.STAFF)).thenReturn(false);

        String redirect = service.complete(request, "code", state);

        assertThat(redirect).isEqualTo("http://localhost:5173/settings?kakao=linked");
        assertThat(teacher.getAccountId()).isEqualTo(11L);
        verify(identityRepository).save(argThat(identity -> identity.getProvider() == OAuthProvider.KAKAO
                && identity.getProviderSubject().equals("new-subject")));
        verify(personaRepository).save(argThat(grant -> grant.getPersona() == AccountPersona.STAFF));
    }

    @Test
    void stateCannotBeReused() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        String state = query(service.startLogin(request), "state");

        assertThatThrownBy(() -> service.complete(request, "code", state + "tampered"))
                .isInstanceOf(KakaoAuthException.class)
                .extracting("code").isEqualTo("KAKAO_STATE_INVALID");
        assertThatThrownBy(() -> service.complete(request, "code", state))
                .isInstanceOf(KakaoAuthException.class)
                .extracting("code").isEqualTo("KAKAO_STATE_INVALID");
        verifyNoInteractions(tokenClient);
    }

    private String query(String url, String name) {
        return UriComponentsBuilder.fromUriString(url).build().getQueryParams().getFirst(name);
    }
}
