package com.example.service.notebook;

import com.example.repository.TeacherRepository;
import com.example.service.notebook.NotebookTypes.Owner;
import org.springframework.stereotype.Component;

/** Personal question allowance only; global cost limits and access checks still apply. */
@Component
public class NotebookDailyLimitPolicy {
    private final TeacherRepository teachers;

    public NotebookDailyLimitPolicy(TeacherRepository teachers) { this.teachers = teachers; }

    public boolean exempt(Owner owner) {
        // Resolve the authenticated teacher ID on the server, never a client-supplied username.
        return owner != null && "TEACHER".equals(owner.role()) && owner.userId() != null
                && teachers.findById(owner.userId()).map(t -> "suhui".equals(t.getUsername())).orElse(false);
    }
}
