package com.example.service.notebook;

import com.example.entity.Teacher;
import com.example.repository.TeacherRepository;
import com.example.service.notebook.NotebookTypes.Owner;
import org.junit.jupiter.api.Test;
import java.util.Optional;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class NotebookDailyLimitPolicyTest {
    @Test void onlyAuthenticatedTeacherWithExactUsernameIsExempt() {
        var repo = mock(TeacherRepository.class);
        var policy = new NotebookDailyLimitPolicy(repo);
        when(repo.findById(1L)).thenReturn(Optional.of(Teacher.builder().id(1L).username("suhui").build()));
        when(repo.findById(2L)).thenReturn(Optional.of(Teacher.builder().id(2L).username("other").build()));
        when(repo.findById(3L)).thenReturn(Optional.empty());
        assertThat(policy.exempt(new Owner("TEACHER",1L,1L,null,"session","ACADEMY_ADMIN"))).isTrue();
        assertThat(policy.exempt(new Owner("TEACHER",2L,1L,null,"session","ACADEMY_ADMIN"))).isFalse();
        assertThat(policy.exempt(new Owner("TEACHER",3L,1L,null,"session","TEACHER"))).isFalse();
        clearInvocations(repo);
        assertThat(policy.exempt(new Owner("STUDENT",1L,1L,1L,"session","STUDENT"))).isFalse();
        assertThat(policy.exempt(null)).isFalse();
        verifyNoInteractions(repo);
    }
}
