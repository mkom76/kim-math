package com.example.controller;

import com.example.dto.HomeworkDto;
import com.example.dto.HomeworkProblemDto;
import com.example.service.HomeworkService;
import com.example.service.LessonService;
import com.example.dto.LessonDto;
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
@RequestMapping("/api/homeworks")
@RequiredArgsConstructor
public class HomeworkController {
    private final HomeworkService homeworkService;
    private final LessonService lessonService;

    @PreAuthorize("hasRole('TEACHER')")
    @PostMapping("/{id}/lessons")
    public ResponseEntity<List<LessonDto>> assignToLessons(@PathVariable Long id, @RequestBody AssignLessonsRequest request) {
        return ResponseEntity.ok(lessonService.attachHomeworkToLessons(id, request.lessonIds(), request.assignStudents()));
    }

    public record AssignLessonsRequest(List<Long> lessonIds, boolean assignStudents) {}

    @PreAuthorize("hasRole('TEACHER')")
    @GetMapping("/{id}/lessons")
    public ResponseEntity<List<LessonDto>> getAssignedLessons(@PathVariable Long id) {
        return ResponseEntity.ok(homeworkService.getAssignedLessons(id));
    }

    @PreAuthorize("!#archived or hasRole('TEACHER')")
    @GetMapping
    public ResponseEntity<Page<HomeworkDto>> getHomeworks(
            @RequestParam(defaultValue = "false") boolean archived,
            @PageableDefault(sort = "createdAt", direction = Sort.Direction.DESC) Pageable pageable) {
        return ResponseEntity.ok(homeworkService.getHomeworks(pageable, archived));
    }

    @PreAuthorize("hasRole('TEACHER')")
    @PostMapping
    public ResponseEntity<HomeworkDto> createHomework(@RequestBody HomeworkDto dto) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(homeworkService.createHomework(dto));
    }

    @PreAuthorize("hasRole('TEACHER')")
    @PutMapping("/{id}")
    public ResponseEntity<HomeworkDto> updateHomework(
            @PathVariable Long id,
            @RequestBody HomeworkDto dto) {
        return ResponseEntity.ok(homeworkService.updateHomework(id, dto));
    }

    @PreAuthorize("hasRole('TEACHER')")
    @PutMapping("/{id}/archive")
    public ResponseEntity<Void> archive(@PathVariable Long id, @RequestParam boolean archived) {
        homeworkService.setArchived(id, archived);
        return ResponseEntity.noContent().build();
    }

    @PreAuthorize("hasRole('TEACHER')")
    @DeleteMapping("/{id}")
    public ResponseEntity<Void> deleteHomework(@PathVariable Long id) {
        homeworkService.deleteHomework(id);
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/unattached")
    public ResponseEntity<List<HomeworkDto>> getUnattachedHomeworks(
            @RequestParam Long academyId,
            @RequestParam Long classId) {
        return ResponseEntity.ok(homeworkService.getUnattachedHomeworks(academyId, classId));
    }

    @GetMapping("/{id}/problems")
    public ResponseEntity<List<HomeworkProblemDto>> getProblems(@PathVariable Long id) {
        return ResponseEntity.ok(homeworkService.getProblems(id));
    }

    @PreAuthorize("hasRole('TEACHER')")
    @PutMapping("/{id}/problems")
    public ResponseEntity<List<HomeworkProblemDto>> replaceProblems(
            @PathVariable Long id,
            @RequestBody List<HomeworkService.ReplaceProblemItem> items) {
        return ResponseEntity.ok(homeworkService.replaceProblems(id, items));
    }
}
