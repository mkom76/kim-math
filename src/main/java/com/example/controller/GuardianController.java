package com.example.controller;

import com.example.service.GuardianInvitationService;
import com.example.service.GuardianReadService;
import jakarta.servlet.http.HttpSession;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/guardian")
public class GuardianController {
    private final GuardianInvitationService invitationService;
    private final GuardianReadService readService;

    public GuardianController(GuardianInvitationService invitationService, GuardianReadService readService) {
        this.invitationService = invitationService;
        this.readService = readService;
    }

    @PostMapping("/invitations")
    @PreAuthorize("hasRole('TEACHER') and !hasRole('ASSISTANT')")
    public GuardianInvitationService.InvitationResponse createInvitation(@RequestParam Long studentId) {
        return invitationService.create(studentId);
    }

    @GetMapping("/links/status")
    @PreAuthorize("hasRole('STUDENT')")
    public java.util.Map<String, Integer> linkStatus(HttpSession session) {
        return java.util.Map.of("activeCount", invitationService.activeLinkCount(session));
    }

    @DeleteMapping("/links")
    @PreAuthorize("hasRole('STUDENT')")
    public ResponseEntity<Void> revokeStudentLinks(HttpSession session) {
        invitationService.revokeStudentLinks(session);
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/students")
    @PreAuthorize("hasRole('GUARDIAN')")
    public List<GuardianReadService.GuardianStudentSummary> students(HttpSession session) {
        return readService.students(accountId(session));
    }

    @GetMapping("/students/{studentId}")
    @PreAuthorize("hasRole('GUARDIAN')")
    public GuardianReadService.GuardianStudentOverview overview(@PathVariable Long studentId,
                                                               @RequestParam(required = false) Long classId,
                                                               HttpSession session) {
        return readService.overview(accountId(session), studentId, classId);
    }

    @DeleteMapping("/students/{studentId}")
    @PreAuthorize("hasRole('GUARDIAN')")
    public ResponseEntity<Void> unlink(@PathVariable Long studentId, HttpSession session) {
        Object generation = session.getAttribute("guardianLifecycleId");
        if (!(generation instanceof Long lifecycleId)) throw new SecurityException("보호자 재로그인이 필요합니다.");
        readService.unlink(accountId(session), studentId, lifecycleId);
        return ResponseEntity.noContent().build();
    }

    @ExceptionHandler(SecurityException.class)
    public ResponseEntity<?> forbidden(SecurityException exception) {
        return ResponseEntity.status(403).body(java.util.Map.of("message", exception.getMessage()));
    }

    private Long accountId(HttpSession session) {
        Object id = session.getAttribute("userId");
        if (!(id instanceof Long accountId)) throw new SecurityException("보호자 로그인이 필요합니다.");
        return accountId;
    }
}
