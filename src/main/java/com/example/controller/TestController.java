package com.example.controller;

import com.example.dto.CopyTestRequest;
import com.example.dto.TestAnswersDto;
import com.example.dto.TestDto;
import com.example.dto.TestQuestionDto;
import com.example.dto.TestStatsDto;
import com.example.dto.TestSubmissionRosterDto;
import com.example.service.TestService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.web.PageableDefault;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/tests")
@RequiredArgsConstructor
public class TestController {
    private final TestService testService;
    
    @PreAuthorize("!#archived or hasRole('TEACHER')")
    @GetMapping
    public ResponseEntity<Page<TestDto>> getTests(
            @RequestParam(defaultValue = "false") boolean archived,
            @PageableDefault(sort = "createdAt", direction = Sort.Direction.DESC) Pageable pageable) {
        return ResponseEntity.ok(testService.getTests(pageable, archived));
    }
    
    @GetMapping("/{id}")
    public ResponseEntity<TestDto> getTest(@PathVariable Long id) {
        return ResponseEntity.ok(testService.getTest(id));
    }
    
    @PreAuthorize("hasRole('TEACHER')")
    @PostMapping
    public ResponseEntity<TestDto> createTest(@RequestBody TestDto dto) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(testService.createTest(dto));
    }

    @PreAuthorize("hasRole('TEACHER')")
    @PostMapping("/{id}/copy")
    public ResponseEntity<TestDto> copyTest(
            @PathVariable Long id,
            @Valid @RequestBody CopyTestRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(testService.copyTest(id, request));
    }
    
    @PreAuthorize("hasRole('TEACHER')")
    @PutMapping("/{id}")
    public ResponseEntity<TestDto> updateTest(
            @PathVariable Long id, 
            @RequestBody TestDto dto) {
        return ResponseEntity.ok(testService.updateTest(id, dto));
    }
    
    @PreAuthorize("hasRole('TEACHER')")
    @PutMapping("/{id}/archive")
    public ResponseEntity<Void> setArchived(@PathVariable Long id, @RequestParam boolean archived) {
        testService.setArchived(id, archived);
        return ResponseEntity.noContent().build();
    }

    @PreAuthorize("hasRole('TEACHER')")
    @DeleteMapping("/{id}")
    public ResponseEntity<Void> deleteTest(@PathVariable Long id) {
        testService.deleteTest(id);
        return ResponseEntity.noContent().build();
    }
    
    @GetMapping("/{id}/stats")
    public ResponseEntity<TestStatsDto> getTestStats(@PathVariable Long id) {
        return ResponseEntity.ok(testService.getTestStats(id));
    }

    @PreAuthorize("hasRole('TEACHER')")
    @GetMapping("/{id}/submission-roster")
    public ResponseEntity<List<TestSubmissionRosterDto>> getSubmissionRoster(@PathVariable Long id) {
        return ResponseEntity.ok(testService.getSubmissionRoster(id));
    }
    
    @GetMapping("/{id}/questions")
    public ResponseEntity<List<TestQuestionDto>> getTestQuestions(@PathVariable Long id) {
        return ResponseEntity.ok(testService.getTestQuestions(id));
    }
    
    @PreAuthorize("hasRole('TEACHER')")
    @PutMapping("/{id}/answers")
    public ResponseEntity<Void> saveTestAnswers(
            @PathVariable Long id,
            @RequestBody TestAnswersDto dto) {
        dto.setTestId(id);
        testService.saveTestAnswers(dto);
        return ResponseEntity.ok().build();
    }

    @PreAuthorize("hasRole('TEACHER')")
    @PostMapping("/{id}/questions")
    public ResponseEntity<TestQuestionDto> addQuestion(
            @PathVariable Long id,
            @RequestBody TestQuestionDto dto) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(testService.addQuestion(id, dto));
    }

    @PreAuthorize("hasRole('TEACHER')")
    @PostMapping("/{id}/questions/from-textbook")
    public ResponseEntity<List<TestQuestionDto>> addQuestionsFromTextbook(
            @PathVariable Long id,
            @RequestBody List<TestService.FromTextbookItem> items) {
        return ResponseEntity.ok(testService.addQuestionsFromTextbook(id, items));
    }

    @GetMapping("/unattached")
    public ResponseEntity<List<TestDto>> getUnattachedTests(
            @RequestParam Long academyId,
            @RequestParam Long classId) {
        return ResponseEntity.ok(testService.getUnattachedTests(academyId, classId));
    }

    @PreAuthorize("hasRole('TEACHER')")
    @PostMapping("/{id}/recalculate")
    public ResponseEntity<Void> recalculateTestScores(@PathVariable Long id) {
        testService.recalculateScores(id);
        return ResponseEntity.ok().build();
    }

}
