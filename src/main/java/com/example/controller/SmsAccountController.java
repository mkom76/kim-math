package com.example.controller;

import com.example.dto.SmsAccountRequest;
import com.example.dto.SmsAccountStatus;
import com.example.service.sms.AligoClient;
import com.example.service.sms.SmsAccountService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/sms")
@PreAuthorize("hasRole('TEACHER') and @authorizationService.hasGuardianManagementRole()")
@RequiredArgsConstructor
public class SmsAccountController {
    private final SmsAccountService service;

    @GetMapping("/account")
    public SmsAccountStatus account() { return service.status(); }

    @PutMapping("/account")
    public SmsAccountStatus connect(@Valid @RequestBody SmsAccountRequest request) {
        return service.connect(request);
    }

    @DeleteMapping("/account")
    public ResponseEntity<Void> disconnect() {
        service.disconnect();
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/balance")
    public AligoClient.Balance balance() { return service.balance(); }
}
