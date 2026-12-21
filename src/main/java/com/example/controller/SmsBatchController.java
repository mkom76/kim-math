package com.example.controller;

import com.example.dto.SmsBatchDto;
import com.example.dto.SmsBatchSummary;
import com.example.dto.SmsPreviewRequest;
import com.example.service.sms.SmsBatchService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/sms/batches")
@PreAuthorize("hasRole('TEACHER')")
@RequiredArgsConstructor
public class SmsBatchController {
    private final SmsBatchService service;

    @PostMapping("/preview")
    public SmsBatchDto preview(@Valid @RequestBody SmsPreviewRequest request) {
        return service.preview(request);
    }

    @PostMapping("/{id}/send")
    public SmsBatchDto send(@PathVariable Long id) { return service.send(id); }

    @GetMapping
    public List<SmsBatchSummary> list() { return service.list(); }

    @GetMapping("/{id}")
    public SmsBatchDto get(@PathVariable Long id) { return service.get(id); }

    @PostMapping("/{id}/refresh")
    public SmsBatchDto refresh(@PathVariable Long id) { return service.refresh(id); }
}
