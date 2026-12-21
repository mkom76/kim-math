package com.example.controller;

import com.example.dto.GuardianContactUpdateRequest;
import com.example.service.GuardianContactService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequiredArgsConstructor
@RequestMapping("/api/students/guardian-contacts")
@PreAuthorize("hasRole('TEACHER') and !hasRole('ASSISTANT')")
public class GuardianContactController {
    private final GuardianContactService contacts;

    @PutMapping
    public GuardianContactService.Result update(@Valid @RequestBody GuardianContactUpdateRequest request) {
        return contacts.update(request.students());
    }

    @GetMapping("/{studentId}/history")
    public List<GuardianContactService.Change> history(@PathVariable Long studentId) {
        return contacts.history(studentId);
    }
}
