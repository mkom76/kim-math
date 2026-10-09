package com.example.config.security;

import com.example.repository.StudentRepository;
import com.example.repository.TeacherRepository;
import com.example.service.AuthSessionService;
import com.example.service.RememberMeService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockHttpSession;

import jakarta.servlet.FilterChain;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

class RememberMeAuthenticationFilterTest {
    private RememberMeService rememberMeService;
    private AuthSessionService authSessionService;
    private RememberMeAuthenticationFilter filter;
    private MockHttpServletRequest request;
    private MockHttpServletResponse response;
    private FilterChain chain;

    @BeforeEach
    void setUp() {
        rememberMeService = mock(RememberMeService.class);
        authSessionService = mock(AuthSessionService.class);
        filter = new RememberMeAuthenticationFilter(rememberMeService, authSessionService,
                mock(StudentRepository.class), mock(TeacherRepository.class));
        request = new MockHttpServletRequest();
        response = new MockHttpServletResponse();
        chain = mock(FilterChain.class);
    }

    @Test
    void student_signup_preserves_pending_identity_without_restoring_old_pin_login() throws Exception {
        assertPendingSignupIsPreserved("kakaoStudentSignupSubject");
    }

    @Test
    void guardian_signup_preserves_pending_identity_without_restoring_old_pin_login() throws Exception {
        assertPendingSignupIsPreserved("kakaoGuardianSignupSubject");
    }

    @Test
    void oauth_callback_is_not_authenticated_as_the_previous_pin_user() throws Exception {
        assertPendingSignupIsPreserved("kakaoOAuthState");
    }

    @Test
    void ordinary_unauthenticated_request_still_consumes_remember_me_cookie() throws Exception {
        when(rememberMeService.consume(request, response)).thenReturn(Optional.empty());
        filter.doFilter(request, response, chain);
        verify(rememberMeService).consume(request, response);
        verify(chain).doFilter(request, response);
    }

    @Test
    void authenticated_guardian_session_is_not_replaced_by_a_pin_cookie() throws Exception {
        MockHttpSession session = new MockHttpSession();
        session.setAttribute("userId", 42L);
        session.setAttribute("userRole", "GUARDIAN");
        request.setSession(session);
        filter.doFilter(request, response, chain);
        verifyNoInteractions(rememberMeService, authSessionService);
        assertThat(session.getAttribute("userRole")).isEqualTo("GUARDIAN");
    }

    private void assertPendingSignupIsPreserved(String subjectKey) throws Exception {
        MockHttpSession session = new MockHttpSession();
        session.setAttribute(subjectKey, "new-kakao-subject");
        request.setSession(session);
        filter.doFilter(request, response, chain);
        verifyNoInteractions(rememberMeService, authSessionService);
        verify(chain).doFilter(request, response);
        assertThat(session.getAttribute(subjectKey)).isEqualTo("new-kakao-subject");
        assertThat(session.getAttribute("userId")).isNull();
    }
}
