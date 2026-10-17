package com.example.service;

import com.example.config.StudentSignupProperties;
import com.example.dto.StudentReconsentRequest;
import com.example.dto.StudentReconsentStatus;
import com.example.entity.Student;
import com.example.entity.StudentConsent;
import com.example.entity.StudentStatus;
import com.example.exception.ForbiddenException;
import com.example.repository.StudentConsentRepository;
import com.example.repository.StudentRepository;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;

@Service
@RequiredArgsConstructor
public class StudentReconsentService {
    private final StudentRepository studentRepository;
    private final StudentConsentRepository consentRepository;
    private final StudentSignupProperties properties;

    @Value("${app.consent.reconsent-required:true}")
    private boolean reconsentRequired;

    @Transactional(readOnly = true)
    public boolean required(Long studentId) {
        return reconsentRequired && !hasCurrentConsent(studentId);
    }

    @Transactional(readOnly = true)
    public StudentReconsentStatus status(Long studentId) {
        requireActive(studentRepository.findById(studentId).orElse(null));
        return new StudentReconsentStatus(required(studentId), properties.getVersion(), properties.getMinimumAge());
    }

    @Transactional
    public StudentReconsentStatus agree(Long studentId, StudentReconsentRequest request,
                                       HttpServletRequest http) {
        Student student = requireActive(studentRepository.findLockedById(studentId).orElse(null));
        if (request == null || !request.minimumAgeConfirmed() || !request.privacyConsent()) {
            throw new IllegalArgumentException("연령 확인과 개인정보 수집·이용 동의가 필요합니다.");
        }
        if (!properties.getVersion().equals(request.consentVersion())) {
            throw new IllegalArgumentException("동의서가 변경되었습니다. 내용을 다시 확인해 주세요.");
        }
        // The student lock serializes retries, merge and purge. Never rewrite the old evidence.
        if (!hasCurrentConsent(studentId)) {
            consentRepository.save(StudentConsent.builder()
                    .studentId(studentId)
                    .accountId(student.getAccountId())
                    .consentVersion(properties.getVersion())
                    .consentedAt(LocalDateTime.now())
                    .signerType("STUDENT")
                    .consentMethod("SESSION_RECONSENT")
                    .minimumAgeConfirmed(properties.getMinimumAge())
                    .signerIp(truncate(http.getRemoteAddr(), 45))
                    .signerUserAgent(truncate(http.getHeader("User-Agent"), 255))
                    .build());
        }
        // Reconsent does not restore revoked consent, remove withdrawal dates or assign classes.
        return new StudentReconsentStatus(false, properties.getVersion(), properties.getMinimumAge());
    }

    private boolean hasCurrentConsent(Long studentId) {
        return consentRepository.hasCurrentStudentConsent(
                studentId, properties.getVersion(), properties.getMinimumAge());
    }

    private Student requireActive(Student student) {
        if (student == null || student.getStatus() != StudentStatus.ACTIVE) {
            throw new ForbiddenException("이용 가능한 학생 계정이 아닙니다.");
        }
        return student;
    }

    private static String truncate(String value, int maximum) {
        return value == null || value.length() <= maximum ? value : value.substring(0, maximum);
    }
}
