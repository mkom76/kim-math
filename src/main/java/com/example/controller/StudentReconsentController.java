package com.example.controller;

import com.example.dto.StudentReconsentRequest;
import com.example.dto.StudentReconsentStatus;
import com.example.service.StudentReconsentService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/auth/student-consent")
@PreAuthorize("hasRole('STUDENT')")
@RequiredArgsConstructor
public class StudentReconsentController {
    private final StudentReconsentService service;

    @GetMapping
    public StudentReconsentStatus status(Authentication authentication) {
        return service.status((Long) authentication.getPrincipal());
    }

    @PostMapping("/agree")
    public StudentReconsentStatus agree(Authentication authentication,
                                        @Valid @RequestBody StudentReconsentRequest request,
                                        HttpServletRequest http) {
        return service.agree((Long) authentication.getPrincipal(), request, http);
    }
}
