package com.example.controller;

import com.example.dto.StudentHomeworkDto;
import com.example.service.StudentHomeworkService;
import com.example.service.StudentClassContextService;
import jakarta.servlet.http.HttpSession;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/student-homeworks")
@RequiredArgsConstructor
public class StudentHomeworkController {
    private final StudentHomeworkService studentHomeworkService;
    private final StudentClassContextService studentClassContextService;

    @GetMapping("/student/{studentId}")
    public ResponseEntity<List<StudentHomeworkDto>> getByStudentId(
            @PathVariable Long studentId,
            @RequestParam(defaultValue = "false") boolean units,
            HttpSession session) {
        Long activeClassId = studentClassContextService
                .activeClassIdForStudentRequest(session, studentId);
        return ResponseEntity.ok(studentHomeworkService.getByStudentId(studentId, activeClassId, units));
    }

    @PutMapping("/student/{studentId}/homework/{homeworkId}")
    public ResponseEntity<StudentHomeworkDto> updateIncorrectCount(
            @PathVariable Long studentId,
            @PathVariable Long homeworkId,
            @RequestParam(required = false) Long studentHomeworkId,
            @RequestBody Map<String, Object> request) {
        Integer incorrectCount = request.get("incorrectCount") != null ? ((Number) request.get("incorrectCount")).intValue() : null;
        Integer unsolvedCount = request.get("unsolvedCount") != null ? ((Number) request.get("unsolvedCount")).intValue() : null;
        String incorrectQuestions = (String) request.get("incorrectQuestions");
        String unsolvedQuestions = (String) request.get("unsolvedQuestions");
        return ResponseEntity.ok(studentHomeworkService.updateIncorrectCount(studentId, homeworkId, incorrectCount, unsolvedCount, incorrectQuestions, unsolvedQuestions, studentHomeworkId));
    }

    @PutMapping("/student/{studentId}/homework/{homeworkId}/questioned-questions")
    public ResponseEntity<StudentHomeworkDto> updateQuestionedQuestions(
            @PathVariable Long studentId,
            @PathVariable Long homeworkId,
            @RequestParam(required = false) Long studentHomeworkId,
            @RequestBody Map<String, String> request) {
        String questionedQuestions = request.get("questionedQuestions");
        return ResponseEntity.ok(studentHomeworkService.updateQuestionedQuestions(studentId, homeworkId, questionedQuestions, studentHomeworkId));
    }

    @PreAuthorize("hasRole('TEACHER')")
    @PutMapping("/student/{studentId}/homework/{homeworkId}/follow-up")
    public ResponseEntity<StudentHomeworkDto> setFollowUp(
            @PathVariable Long studentId,
            @PathVariable Long homeworkId,
            @RequestParam(required = false) Long studentHomeworkId,
            @RequestBody Map<String, Boolean> request) {
        boolean followUp = Boolean.TRUE.equals(request.get("followUp"));
        return ResponseEntity.ok(studentHomeworkService.setFollowUp(studentId, homeworkId, followUp, studentHomeworkId));
    }

    @GetMapping("/student/{studentId}/follow-ups")
    public ResponseEntity<List<StudentHomeworkDto>> getFollowUps(@PathVariable Long studentId) {
        return ResponseEntity.ok(studentHomeworkService.getFollowUpsByStudent(studentId));
    }
}
