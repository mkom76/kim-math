package com.example.controller;

import com.example.dto.StudentDto;
import com.example.dto.StudentPrivacyPurgePreviewDto;
import com.example.dto.StudentPrivacyPurgeRequest;
import com.example.dto.StudentPrivacyPurgeResultDto;
import com.example.service.StudentPrivacyPurgeService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/admin/student-privacy")
@RequiredArgsConstructor
@PreAuthorize("hasRole('ACADEMY_ADMIN')")
public class AdminStudentPrivacyController {
    private final StudentPrivacyPurgeService privacyService;

    @GetMapping("/expired")
    public List<StudentDto> expired() {
        return privacyService.getExpiredStudents();
    }

    @PostMapping("/{studentId}/preview")
    public StudentPrivacyPurgePreviewDto preview(
            @PathVariable Long studentId,
            @Valid @RequestBody StudentPrivacyPurgeRequest request) {
        return privacyService.preview(studentId, request);
    }

    @PostMapping("/{studentId}/purge")
    public StudentPrivacyPurgeResultDto purge(
            @PathVariable Long studentId,
            @Valid @RequestBody StudentPrivacyPurgeRequest request) {
        return privacyService.purge(studentId, request);
    }
}
