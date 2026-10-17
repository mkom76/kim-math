package com.example.service;

import com.example.dto.StudentNotificationDto;
import com.example.entity.StudentNotification;
import com.example.exception.ForbiddenException;
import com.example.repository.StudentNotificationRepository;
import com.example.repository.StudentRepository;
import com.example.entity.StudentStatus;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;

@Service
@RequiredArgsConstructor
public class StudentNotificationService {
    private static final int INBOX_LIMIT = 100;

    private final StudentNotificationRepository repository;
    private final StudentRepository studentRepository;

    @Transactional
    public void createForStudents(List<Long> studentIds,
                                  String type,
                                  String title,
                                  String body,
                                  String targetPath,
                                  String sourceKey) {
        if (studentIds == null || studentIds.isEmpty()) return;
        // The same sorted profile locks are used by merge/purge. A delayed producer
        // must not recreate a notification after the student's deletion commits.
        var ids = studentIds.stream().filter(java.util.Objects::nonNull).distinct().sorted().toList();
        if (ids.isEmpty()) return;
        for (var student : studentRepository.findAllLockedById(ids)) {
            if (student.getStatus() != StudentStatus.ACTIVE) continue;
            Long studentId = student.getId();
            if (sourceKey != null && repository.existsByStudentIdAndSourceKey(studentId, sourceKey)) {
                continue;
            }
            repository.save(StudentNotification.builder()
                    .studentId(studentId)
                    .type(type == null || type.isBlank() ? "GENERAL" : type)
                    .title(title)
                    .body(body)
                    .targetPath(targetPath)
                    .sourceKey(sourceKey)
                    .build());
        }
    }

    @Transactional(readOnly = true)
    public List<StudentNotificationDto> getInbox(Long studentId) {
        return repository.findByStudentIdOrderByCreatedAtDesc(
                        studentId, PageRequest.of(0, INBOX_LIMIT)).stream()
                .map(StudentNotificationDto::from)
                .toList();
    }

    @Transactional(readOnly = true)
    public long getUnreadCount(Long studentId) {
        return repository.countByStudentIdAndReadAtIsNull(studentId);
    }

    @Transactional
    public StudentNotificationDto markRead(Long studentId, Long notificationId) {
        StudentNotification notification = repository.findById(notificationId)
                .orElseThrow(() -> new IllegalArgumentException("알림을 찾을 수 없습니다"));
        if (!notification.getStudentId().equals(studentId)) {
            throw new ForbiddenException("다른 학생의 알림에 접근할 수 없습니다");
        }
        if (notification.getReadAt() == null) {
            notification.setReadAt(LocalDateTime.now());
        }
        return StudentNotificationDto.from(notification);
    }

    @Transactional
    public StudentNotificationDto markReadBySourceKey(Long studentId, String sourceKey) {
        if (sourceKey == null || sourceKey.isBlank() || sourceKey.length() > 120) {
            throw new IllegalArgumentException("올바른 알림 식별자가 필요합니다");
        }
        StudentNotification notification = repository.findByStudentIdAndSourceKey(studentId, sourceKey)
                .orElseThrow(() -> new IllegalArgumentException("알림을 찾을 수 없습니다"));
        if (notification.getReadAt() == null) {
            notification.setReadAt(LocalDateTime.now());
        }
        return StudentNotificationDto.from(notification);
    }

    @Transactional
    public int markAllRead(Long studentId) {
        return repository.markAllRead(studentId, LocalDateTime.now());
    }
}
