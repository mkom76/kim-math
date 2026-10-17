package com.example.controller;

import com.example.dto.StudentDto;
import com.example.dto.StudentPrivacyConfirmationRequest;
import com.example.service.StudentRetentionService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/admin/students")
@RequiredArgsConstructor
@PreAuthorize("hasRole('ACADEMY_ADMIN')")
public class AdminStudentRetentionController {
    private final StudentRetentionService retentionService;

    @PostMapping("/{studentId}/withdraw")
    public StudentDto withdraw(@PathVariable Long studentId,
                               @Valid @RequestBody StudentPrivacyConfirmationRequest request) {
        return retentionService.withdraw(studentId, request.confirmationStudentId());
    }

    @PostMapping("/{studentId}/restore")
    public StudentDto restore(@PathVariable Long studentId,
                              @Valid @RequestBody StudentPrivacyConfirmationRequest request) {
        return retentionService.restore(studentId, request.confirmationStudentId());
    }
}
