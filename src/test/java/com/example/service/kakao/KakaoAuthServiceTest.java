package com.example.service.kakao;

import com.example.config.KakaoAuthProperties;
import com.example.entity.*;
import com.example.repository.*;
import com.example.service.AuthSessionService;
import com.example.service.GuardianLifecycleService;
import com.example.service.StudentClassContextService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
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
    @Mock StudentClassContextService studentClassContextService;
    @Mock KakaoUnlinkService kakaoUnlinkService;
    @Mock GuardianLifecycleService guardianLifecycleService;

    private KakaoAuthService service;

    @BeforeEach
    void setUp() {
        KakaoAuthProperties properties = new KakaoAuthProperties();
        properties.setClientId("client-id");
        properties.setClientSecret("client-secret");
        service = new KakaoAuthService(properties, tokenClient, idTokenVerifier,
                accountRepository, identityRepository, personaRepository, teacherRepository,
                studentRepository, membershipRepository, guardianLinkRepository,
                new AuthSessionService(studentClassContextService), kakaoUnlinkService, guardianLifecycleService);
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
        when(studentRepository.findLockedByAccountId(12L)).thenReturn(Optional.of(student));

        assertThat(service.complete(request, "code", state))
                .isEqualTo("http://localhost:5173/student/dashboard");
        assertThat(request.getSession().getAttribute("userRole")).isEqualTo("STUDENT");
        assertThat(student.getLastLoginAt()).isNotNull();
        verify(studentClassContextService).initialize(request.getSession(), 5L);
    }

    @Test
    void unlinkedGuardianContinuesFromStudentInvitation() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        String state = query(service.startLogin(request, "guardian", "invite-token"), "state");
        when(tokenClient.exchange("code")).thenReturn(new KakaoTokenResponse(null, null, null, null, "id-token"));
        when(idTokenVerifier.verifyAndGetSubject(eq("id-token"), any())).thenReturn("guardian-subject");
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
        when(accountRepository.findLockedById(20L)).thenReturn(Optional.of(account));
        when(guardianLifecycleService.registerUse(eq(account), any())).thenReturn(
                GuardianAccountLifecycle.builder().id(30L).accountId(20L).build());
        when(guardianLinkRepository.findByGuardianAccountIdAndStatus(20L, GuardianLinkStatus.ACTIVE))
                .thenReturn(List.of());

        assertThat(service.complete(request, "code", state)).isEqualTo("http://localhost:5173/guardian");
        assertThat(request.getSession().getAttribute("userId")).isEqualTo(20L);
        assertThat(request.getSession().getAttribute("userRole")).isEqualTo("GUARDIAN");
        assertThat(request.getSession().getAttribute("guardianLifecycleId")).isEqualTo(30L);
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
        when(teacherRepository.findLockedById(3L)).thenReturn(Optional.of(teacher));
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

    @Test
    void existingGuardianStillVerifiesNewInvitationAndDoesNotRetainOldRole() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.getSession().setAttribute("userId", 20L);
        request.getSession().setAttribute("userRole", "GUARDIAN");
        request.getSession().setAttribute("activeStudentClassId", 99L);
        request.getSession().setAttribute("activeRole", "ACADEMY_ADMIN");
        String state = query(service.startLogin(request, "guardian", "another-student-invite"), "state");
        when(tokenClient.exchange("code")).thenReturn(new KakaoTokenResponse(null, null, null, null, "id-token"));
        when(idTokenVerifier.verifyAndGetSubject(eq("id-token"), any())).thenReturn("existing-guardian");

        assertThat(service.complete(request, "code", state)).isEqualTo("http://localhost:5173/signup/guardian");

        assertThat(service.requirePendingGuardianSignup(request.getSession()).subject()).isEqualTo("existing-guardian");
        assertThat(service.requirePendingGuardianSignup(request.getSession()).invitation()).isEqualTo("another-student-invite");
        assertThat(request.getSession().getAttribute("userRole")).isNull();
        assertThat(request.getSession().getAttribute("userId")).isNull();
        assertThat(request.getSession().getAttribute("activeStudentClassId")).isNull();
        assertThat(request.getSession().getAttribute("activeRole")).isNull();
        verifyNoInteractions(identityRepository, accountRepository, guardianLinkRepository);
    }

    @Test
    void startingAnotherPersonaClearsOldSignupAndInvitationState() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.getSession().setAttribute("kakaoStudentSignupSubject", "old-subject");
        request.getSession().setAttribute("kakaoGuardianSignupSubject", "old-guardian");
        service.acceptGuardianInvitation(request.getSession(), "old-invite");

        service.startLogin(request, "teacher");

        assertThat(request.getSession().getAttribute("kakaoStudentSignupSubject")).isNull();
        assertThat(request.getSession().getAttribute("kakaoGuardianSignupSubject")).isNull();
        assertThat(request.getSession().getAttribute("kakaoOAuthGuardianInvite")).isNull();
    }

    @Test
    void guardianInvitationExchangedThroughPostSurvivesLoginStart() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        service.acceptGuardianInvitation(request.getSession(), "post-invite");
        String state = query(service.startLogin(request, "guardian"), "state");
        when(tokenClient.exchange("code")).thenReturn(new KakaoTokenResponse(null, null, null, null, "id-token"));
        when(idTokenVerifier.verifyAndGetSubject(eq("id-token"), any())).thenReturn("guardian-subject");

        assertThat(service.complete(request, "code", state)).isEqualTo("http://localhost:5173/signup/guardian");
        assertThat(service.requirePendingGuardianSignup(request.getSession()).invitation()).isEqualTo("post-invite");
    }

    @Test
    void revokedLinkedStudentCannotBindSession() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        String state = query(service.startLogin(request, "student"), "state");
        Account account = Account.builder().id(12L).build();
        OAuthIdentity identity = OAuthIdentity.builder().account(account).provider(OAuthProvider.KAKAO)
                .providerSubject("student-subject").build();
        when(tokenClient.exchange("code")).thenReturn(new KakaoTokenResponse(null, null, null, null, "id-token"));
        when(idTokenVerifier.verifyAndGetSubject(eq("id-token"), any())).thenReturn("student-subject");
        when(identityRepository.findByProviderAndProviderSubject(OAuthProvider.KAKAO, "student-subject"))
                .thenReturn(Optional.of(identity));
        when(studentRepository.findLockedByAccountId(12L)).thenReturn(Optional.of(Student.builder()
                .id(5L).status(StudentStatus.REVOKED).build()));

        assertThatThrownBy(() -> service.complete(request, "code", state))
                .isInstanceOf(KakaoAuthException.class).extracting("code").isEqualTo("STUDENT_INACTIVE");
        assertThat(request.getSession().getAttribute("userId")).isNull();
        verifyNoInteractions(studentClassContextService);
    }

    @Test
    void alreadyLinkedTeacherCannotAddDifferentKakaoSubject() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.getSession().setAttribute("userId", 3L);
        request.getSession().setAttribute("userRole", "TEACHER");
        String state = query(service.startTeacherLink(request), "state");
        Teacher teacher = Teacher.builder().id(3L).accountId(11L).name("교사").build();
        when(tokenClient.exchange("code")).thenReturn(new KakaoTokenResponse(null, null, null, null, "id-token"));
        when(idTokenVerifier.verifyAndGetSubject(eq("id-token"), any())).thenReturn("different-subject");
        when(teacherRepository.findLockedById(3L)).thenReturn(Optional.of(teacher));
        when(identityRepository.findByProviderAndProviderSubject(OAuthProvider.KAKAO, "different-subject"))
                .thenReturn(Optional.empty());
        when(identityRepository.findByAccount_IdAndProvider(11L, OAuthProvider.KAKAO))
                .thenReturn(Optional.of(OAuthIdentity.builder().providerSubject("original-subject").build()));

        assertThatThrownBy(() -> service.complete(request, "code", state))
                .isInstanceOf(KakaoAuthException.class).extracting("code").isEqualTo("TEACHER_ALREADY_LINKED");
        verify(identityRepository, never()).save(any());
        verifyNoInteractions(accountRepository);
        assertThat(teacher.getAccountId()).isEqualTo(11L);
    }

    @ParameterizedTest
    @ValueSource(strings = {"student", "guardian", "teacher"})
    void loginStartClearsPreviousRoleAndTenantBeforeCallback(String persona) {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.getSession().setAttribute("userId", 3L);
        request.getSession().setAttribute("userRole", "TEACHER");
        request.getSession().setAttribute("userName", "이전 교사");
        request.getSession().setAttribute("activeAcademyId", 1L);
        request.getSession().setAttribute("activeRole", "ACADEMY_ADMIN");
        request.getSession().setAttribute("studentAcademyId", 1L);
        request.getSession().setAttribute("activeStudentClassId", 99L);
        request.getSession().setAttribute("activeStudentClassReadOnly", true);
        request.getSession().setAttribute("kakaoStudentSignupSubject", "old-student");
        request.getSession().setAttribute("kakaoGuardianSignupSubject", "old-guardian");

        String state = query(service.startLogin(request, persona), "state");

        assertThat(request.getSession().getAttribute("userId")).isNull();
        assertThat(request.getSession().getAttribute("userRole")).isNull();
        assertThat(request.getSession().getAttribute("userName")).isNull();
        assertThat(request.getSession().getAttribute("activeAcademyId")).isNull();
        assertThat(request.getSession().getAttribute("activeRole")).isNull();
        assertThat(request.getSession().getAttribute("studentAcademyId")).isNull();
        assertThat(request.getSession().getAttribute("activeStudentClassId")).isNull();
        assertThat(request.getSession().getAttribute("activeStudentClassReadOnly")).isNull();
        assertThat(request.getSession().getAttribute("kakaoStudentSignupSubject")).isNull();
        assertThat(request.getSession().getAttribute("kakaoGuardianSignupSubject")).isNull();
        assertThat(request.getSession().getAttribute("kakaoOAuthState")).isEqualTo(state);
        assertThat(request.getSession().getAttribute("kakaoOAuthPersona")).isEqualTo(persona.toUpperCase());
    }

    @Test
    void guardianLoginStartPreservesPostedInvitationWhileClearingPriorRole() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.getSession().setAttribute("userId", 4L);
        request.getSession().setAttribute("userRole", "STUDENT");
        request.getSession().setAttribute("activeStudentClassId", 99L);
        service.acceptGuardianInvitation(request.getSession(), "posted-invitation");

        service.startLogin(request, "guardian");

        assertThat(request.getSession().getAttribute("userRole")).isNull();
        assertThat(request.getSession().getAttribute("activeStudentClassId")).isNull();
        assertThat(request.getSession().getAttribute("kakaoOAuthGuardianInvite")).isEqualTo("posted-invitation");
    }

    @Test
    void teacherLinkStartPreservesAuthenticatedTeacherAndTenant() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.getSession().setAttribute("userId", 3L);
        request.getSession().setAttribute("userRole", "TEACHER");
        request.getSession().setAttribute("activeAcademyId", 1L);
        request.getSession().setAttribute("activeRole", "ACADEMY_ADMIN");
        request.getSession().setAttribute("kakaoStudentSignupSubject", "old-student");
        request.getSession().setAttribute("kakaoGuardianSignupSubject", "old-guardian");

        String state = query(service.startTeacherLink(request), "state");

        assertThat(request.getSession().getAttribute("userId")).isEqualTo(3L);
        assertThat(request.getSession().getAttribute("userRole")).isEqualTo("TEACHER");
        assertThat(request.getSession().getAttribute("activeAcademyId")).isEqualTo(1L);
        assertThat(request.getSession().getAttribute("activeRole")).isEqualTo("ACADEMY_ADMIN");
        assertThat(request.getSession().getAttribute("kakaoStudentSignupSubject")).isNull();
        assertThat(request.getSession().getAttribute("kakaoGuardianSignupSubject")).isNull();
        assertThat(request.getSession().getAttribute("kakaoOAuthTeacherId")).isEqualTo(3L);
        assertThat(request.getSession().getAttribute("kakaoOAuthFlow")).isEqualTo("LINK_TEACHER");
        assertThat(request.getSession().getAttribute("kakaoOAuthState")).isEqualTo(state);
    }

    @ParameterizedTest
    @ValueSource(strings = {"student", "guardian", "teacher"})
    void pending_unlink_blocks_every_kakao_persona_before_account_lookup(String persona) {
        MockHttpServletRequest request = new MockHttpServletRequest();
        String state = query(service.startLogin(request, persona), "state");
        when(tokenClient.exchange("code")).thenReturn(new KakaoTokenResponse(null, null, null, null, "id-token"));
        when(idTokenVerifier.verifyAndGetSubject(eq("id-token"), any())).thenReturn("123456789");
        doThrow(new KakaoAuthException("KAKAO_UNLINK_PENDING", "연결 해제 대기"))
                .when(kakaoUnlinkService).assertNotPending("123456789");

        assertThatThrownBy(() -> service.complete(request, "code", state))
                .isInstanceOf(KakaoAuthException.class)
                .extracting("code").isEqualTo("KAKAO_UNLINK_PENDING");
        verifyNoInteractions(identityRepository, accountRepository, studentRepository, teacherRepository);
        assertThat(request.getSession().getAttribute("userId")).isNull();
        assertThat(request.getSession().getAttribute("kakaoStudentSignupSubject")).isNull();
        assertThat(request.getSession().getAttribute("kakaoGuardianSignupSubject")).isNull();
    }

    private String query(String url, String name) {
        return UriComponentsBuilder.fromUriString(url).build().getQueryParams().getFirst(name);
    }
}
