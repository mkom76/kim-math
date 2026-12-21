package com.example.service;

import com.example.config.GuardianSignupProperties;
import com.example.config.KakaoAuthProperties;
import com.example.entity.GuardianContact;
import com.example.entity.GuardianInvitation;
import com.example.entity.Student;
import com.example.entity.StudentStatus;
import com.example.exception.ForbiddenException;
import com.example.repository.GuardianInvitationRepository;
import com.example.repository.StudentGuardianLinkRepository;
import com.example.repository.StudentRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.web.MockHttpSession;

import java.util.Optional;
import java.util.List;
import com.example.entity.StudentGuardianLink;
import com.example.entity.GuardianLinkStatus;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class GuardianInvitationServiceTest {
    @Mock GuardianInvitationRepository repository;
    @Mock StudentGuardianLinkRepository linkRepository;
    @Mock StudentRepository studentRepository;
    @Mock AuthorizationService authorizationService;
    @Mock GuardianLifecycleService lifecycleService;

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void storesOnlyHashOfOneTimeInvitation(boolean secondaryOnly) {
        KakaoAuthProperties kakao = new KakaoAuthProperties();
        GuardianInvitationService service = new GuardianInvitationService(repository,
                new GuardianSignupProperties(), kakao, linkRepository, studentRepository, lifecycleService, authorizationService);
        Student student = Student.builder().id(4L).build();
        student.getGuardianContacts().add(new GuardianContact(null, "보호자", "010-1111-1111", !secondaryOnly, false));
        when(studentRepository.findLockedById(4L)).thenReturn(Optional.of(student));

        GuardianInvitationService.InvitationResponse response = service.create(4L);

        verify(authorizationService).assertCanInviteGuardian(any(Student.class));
        String token = response.invitationUrl().substring(response.invitationUrl().indexOf('#') + 1);
        ArgumentCaptor<GuardianInvitation> captor = ArgumentCaptor.forClass(GuardianInvitation.class);
        verify(repository).save(captor.capture());
        assertThat(captor.getValue().getTokenHash()).isEqualTo(GuardianInvitationService.hash(token));
        assertThat(captor.getValue().getTokenHash()).doesNotContain(token);
        assertThat(response.invitationUrl()).contains("/guardian/join#");
        assertThat(captor.getValue().getExpiresAt()).isAfter(java.time.LocalDateTime.now().plusDays(6));
    }

    @Test
    void staleDeletedStudentSessionCannotCreateOrRevokeGuardianLinks() {
        GuardianInvitationService service = new GuardianInvitationService(repository,
                new GuardianSignupProperties(), new KakaoAuthProperties(), linkRepository, studentRepository, lifecycleService, authorizationService);
        MockHttpSession session = new MockHttpSession();
        session.setAttribute("userRole", "STUDENT");
        session.setAttribute("userId", 4L);
        when(studentRepository.findLockedById(4L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.create(4L)).isInstanceOf(ForbiddenException.class);
        assertThatThrownBy(() -> service.revokeStudentLinks(session)).isInstanceOf(ForbiddenException.class);

        verifyNoInteractions(repository, linkRepository);
    }

    @Test
    void inactiveStudentCannotReceiveInvitation() {
        GuardianInvitationService service = new GuardianInvitationService(repository,
                new GuardianSignupProperties(), new KakaoAuthProperties(), linkRepository, studentRepository, lifecycleService, authorizationService);
        when(studentRepository.findLockedById(4L)).thenReturn(Optional.of(
                Student.builder().id(4L).status(StudentStatus.REVOKED).build()));

        assertThatThrownBy(() -> service.create(4L)).isInstanceOf(ForbiddenException.class);
        verifyNoInteractions(repository, linkRepository);
    }

    @Test
    void missingGuardianPhoneDoesNotCreateAnUnusableLink() {
        GuardianInvitationService service = new GuardianInvitationService(repository,
                new GuardianSignupProperties(), new KakaoAuthProperties(), linkRepository,
                studentRepository, lifecycleService, authorizationService);
        when(studentRepository.findLockedById(4L)).thenReturn(Optional.of(Student.builder().id(4L).build()));
        assertThatThrownBy(() -> service.create(4L)).isInstanceOf(IllegalArgumentException.class);
        verifyNoInteractions(repository);
    }

    @Test
    void revokingGuardianAccessAlsoInvalidatesOutstandingInvitations() {
        GuardianInvitationService service = new GuardianInvitationService(repository,
                new GuardianSignupProperties(), new KakaoAuthProperties(), linkRepository, studentRepository, lifecycleService, authorizationService);
        MockHttpSession session = new MockHttpSession();
        session.setAttribute("userRole", "STUDENT");
        session.setAttribute("userId", 4L);
        StudentGuardianLink link = StudentGuardianLink.builder().id(2L).studentId(4L)
                .guardianAccountId(9L).status(GuardianLinkStatus.ACTIVE).build();
        when(studentRepository.findLockedById(4L)).thenReturn(Optional.of(Student.builder().id(4L).build()));
        when(linkRepository.findGuardianAccountIdsByStudentIdAndStatus(4L, GuardianLinkStatus.ACTIVE)).thenReturn(List.of(9L));
        when(linkRepository.findLockedByGuardianAccountIdAndStudentId(9L, 4L)).thenReturn(Optional.of(link));

        service.revokeStudentLinks(session);

        assertThat(link.getStatus()).isEqualTo(GuardianLinkStatus.REVOKED);
        verify(linkRepository).saveAllAndFlush(List.of(link));
        verify(lifecycleService).lockAccounts(List.of(9L));
        verify(lifecycleService).disconnected(eq(List.of(9L)), any(java.time.LocalDateTime.class));
        verify(repository).revokeUnusedByStudentId(eq(4L), any(java.time.LocalDateTime.class));
    }
}
