package com.example.config.security;

import com.example.entity.Account;
import com.example.entity.AccountStatus;
import com.example.entity.Student;
import com.example.entity.StudentStatus;
import com.example.entity.TeacherAcademyRole;
import com.example.repository.AccountRepository;
import com.example.repository.GuardianAccountLifecycleRepository;
import com.example.repository.StudentRepository;
import com.example.service.RememberMeService;
import com.example.service.StudentReconsentService;
import jakarta.servlet.FilterChain;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;

import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

class SessionAuthenticationFilterTest {
    private StudentRepository studentRepository;
    private AccountRepository accountRepository;
    private GuardianAccountLifecycleRepository lifecycleRepository;
    private RememberMeService rememberMeService;
    private SessionAuthenticationFilter filter;
    private MockHttpServletRequest request;
    private MockHttpServletResponse response;

    @BeforeEach
    void setUp() {
        studentRepository = mock(StudentRepository.class);
        accountRepository = mock(AccountRepository.class);
        lifecycleRepository = mock(GuardianAccountLifecycleRepository.class);
        rememberMeService = mock(RememberMeService.class);
        filter = new SessionAuthenticationFilter(studentRepository, accountRepository, rememberMeService,
                mock(StudentReconsentService.class), lifecycleRepository);
        request = new MockHttpServletRequest();
        response = new MockHttpServletResponse();
        SecurityContextHolder.clearContext();
        TenantContext.clear();
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
        TenantContext.clear();
    }

    @Test
    void active_student_is_validated_before_tenant_context_and_keeps_selected_class() throws Exception {
        MockHttpSession session = session("STUDENT");
        session.setAttribute("studentAcademyId", 7L);
        session.setAttribute("activeStudentClassId", 19L);
        session.setAttribute("activeStudentClassReadOnly", true);
        when(studentRepository.findById(42L)).thenAnswer(invocation -> {
            assertThat(TenantContext.current()).isNull();
            return Optional.of(Student.builder().id(42L).status(StudentStatus.ACTIVE).build());
        });

        filter.doFilter(request, response, (req, res) -> {
            assertThat(SecurityContextHolder.getContext().getAuthentication().getPrincipal()).isEqualTo(42L);
            assertThat(SecurityContextHolder.getContext().getAuthentication().getAuthorities())
                    .extracting(GrantedAuthority::getAuthority).containsExactly("ROLE_STUDENT");
            assertThat(TenantContext.current().academyId()).isEqualTo(7L);
            assertThat(TenantContext.current().studentClassId()).isEqualTo(19L);
            assertThat(TenantContext.current().studentClassReadOnly()).isTrue();
        });

        assertThat(TenantContext.current()).isNull();
        verifyNoInteractions(accountRepository, rememberMeService);
    }

    @ParameterizedTest
    @EnumSource(value = StudentStatus.class, names = {"PENDING_CONSENT", "REVOKED"})
    void non_active_student_cannot_continue_an_existing_session(StudentStatus status) throws Exception {
        MockHttpSession session = session("STUDENT");
        when(studentRepository.findById(42L)).thenReturn(
                Optional.of(Student.builder().id(42L).status(status).build()));

        filter.doFilter(request, response, assertUnauthenticated());

        assertThat(session.getAttribute("userId")).isNull();
        assertThat(session.getAttribute("userRole")).isNull();
        verify(rememberMeService).clear(request, response);
    }

    @Test
    void every_session_of_a_deleted_student_is_rejected_including_a_restored_security_context() throws Exception {
        when(studentRepository.findById(42L)).thenReturn(Optional.empty());
        for (int i = 0; i < 2; i++) {
            request = new MockHttpServletRequest();
            MockHttpSession session = session("STUDENT");
            session.setAttribute("studentAcademyId", 7L);
            session.setAttribute("activeStudentClassId", 19L);
            var authentication = new UsernamePasswordAuthenticationToken(42L, null,
                    List.of(new SimpleGrantedAuthority("ROLE_STUDENT")));
            SecurityContextHolder.getContext().setAuthentication(authentication);
            session.setAttribute(HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY,
                    SecurityContextHolder.getContext());

            filter.doFilter(request, response, assertUnauthenticated());

            assertThat(session.getAttribute("userId")).isNull();
            assertThat(session.getAttribute("studentAcademyId")).isNull();
            assertThat(session.getAttribute("activeStudentClassId")).isNull();
            assertThat(session.getAttribute(HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY))
                    .isNull();
        }
        verify(studentRepository, times(2)).findById(42L);
    }

    @Test
    void active_guardian_account_stays_authenticated_without_requiring_any_particular_student_link() throws Exception {
        session("GUARDIAN");
        when(accountRepository.findById(42L)).thenReturn(Optional.of(Account.builder().id(42L).build()));
        when(lifecycleRepository.isActiveSession(42L, 71L)).thenReturn(true);

        filter.doFilter(request, response, (req, res) -> {
            assertThat(SecurityContextHolder.getContext().getAuthentication().getAuthorities())
                    .extracting(GrantedAuthority::getAuthority).containsExactly("ROLE_GUARDIAN");
            assertThat(TenantContext.current()).isNull();
        });

        verifyNoInteractions(studentRepository, rememberMeService);
    }

    @Test
    void active_account_without_a_matching_guardian_generation_cannot_restore_an_old_session() throws Exception {
        MockHttpSession session = session("GUARDIAN");
        when(accountRepository.findById(42L)).thenReturn(Optional.of(Account.builder().id(42L).build()));
        when(lifecycleRepository.isActiveSession(42L, 71L)).thenReturn(false);

        filter.doFilter(request, response, assertUnauthenticated());

        assertThat(session.getAttribute("guardianLifecycleId")).isNull();
        verify(rememberMeService).clear(request, response);
    }

    @Test
    void guardian_session_without_a_generation_is_not_silently_migrated() throws Exception {
        MockHttpSession session = session("GUARDIAN");
        session.removeAttribute("guardianLifecycleId");
        when(accountRepository.findById(42L)).thenReturn(Optional.of(Account.builder().id(42L).build()));

        filter.doFilter(request, response, assertUnauthenticated());

        assertThat(session.getAttribute("userId")).isNull();
        verify(rememberMeService).clear(request, response);
    }

    @ParameterizedTest
    @EnumSource(value = AccountStatus.class, names = {"SUSPENDED", "DELETED"})
    void inactive_guardian_account_is_rejected(AccountStatus status) throws Exception {
        MockHttpSession session = session("GUARDIAN");
        when(accountRepository.findById(42L)).thenReturn(Optional.of(
                Account.builder().id(42L).status(status).build()));

        filter.doFilter(request, response, assertUnauthenticated());

        assertThat(session.getAttribute("userId")).isNull();
        verify(rememberMeService).clear(request, response);
    }

    @Test
    void deleted_guardian_account_is_rejected() throws Exception {
        session("GUARDIAN");
        when(accountRepository.findById(42L)).thenReturn(Optional.empty());
        filter.doFilter(request, response, assertUnauthenticated());
        verify(rememberMeService).clear(request, response);
    }

    @Test
    void rejecting_an_old_identity_preserves_csrf_and_a_new_kakao_signup() throws Exception {
        MockHttpSession session = session("STUDENT");
        session.setAttribute("kakaoStudentSignupSubject", "new-subject");
        session.setAttribute("csrf-token", "current-csrf-token");
        when(studentRepository.findById(42L)).thenReturn(Optional.empty());

        filter.doFilter(request, response, assertUnauthenticated());

        assertThat(session.isInvalid()).isFalse();
        assertThat(session.getAttribute("kakaoStudentSignupSubject")).isEqualTo("new-subject");
        assertThat(session.getAttribute("csrf-token")).isEqualTo("current-csrf-token");
    }

    @Test
    void public_oauth_callback_keeps_pending_state_without_creating_authentication() throws Exception {
        MockHttpSession session = new MockHttpSession();
        session.setAttribute("kakaoOAuthState", "pending-state");
        request.setSession(session);

        filter.doFilter(request, response, assertUnauthenticated());

        assertThat(session.getAttribute("kakaoOAuthState")).isEqualTo("pending-state");
        verifyNoInteractions(studentRepository, accountRepository, rememberMeService);
    }

    @Test
    void teacher_context_is_rebuilt_and_cleared_after_the_chain() throws Exception {
        MockHttpSession session = session("TEACHER");
        session.setAttribute("activeAcademyId", 7L);
        session.setAttribute("activeRole", TeacherAcademyRole.ACADEMY_ADMIN.name());
        filter.doFilter(request, response, (req, res) -> {
            assertThat(TenantContext.current().teacherId()).isEqualTo(42L);
            assertThat(SecurityContextHolder.getContext().getAuthentication().getAuthorities())
                    .extracting(GrantedAuthority::getAuthority).containsExactly("ROLE_ACADEMY_ADMIN");
        });
        assertThat(TenantContext.current()).isNull();
        verifyNoInteractions(studentRepository, accountRepository, rememberMeService);
    }

    private MockHttpSession session(String role) {
        MockHttpSession session = new MockHttpSession();
        session.setAttribute("userId", 42L);
        session.setAttribute("userRole", role);
        if ("GUARDIAN".equals(role)) session.setAttribute("guardianLifecycleId", 71L);
        session.setAttribute("userName", "로그인 사용자");
        request.setSession(session);
        return session;
    }

    private FilterChain assertUnauthenticated() {
        AtomicBoolean called = new AtomicBoolean();
        return (req, res) -> {
            assertThat(called.getAndSet(true)).isFalse();
            assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
            assertThat(TenantContext.current()).isNull();
        };
    }
}
