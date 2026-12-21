package com.example.dto;

import com.example.entity.GuardianContact;
import com.example.entity.Student;
import com.example.entity.StudentStatus;
import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;
import java.util.List;

@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class StudentDto {
    private Long id;
    private String name;
    private String grade;
    private String school;
    private Long academyId;
    private String academyName;
    private Long classId;
    private String className;
    private List<StudentEnrollmentDto> enrollments;
    @JsonProperty(access = JsonProperty.Access.WRITE_ONLY)
    private String pin;
    private String parentName;
    private String parentPhone;
    private List<GuardianContact> guardianContacts;
    private Long guardianContactVersion;
    private String contactPhone;
    private StudentStatus status;
    private Boolean hideScoresFromStudent;
    private LocalDateTime withdrawnAt;
    private LocalDateTime purgeAfter;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;

    public static StudentDto from(Student student) {
        return StudentDto.builder()
                .id(student.getId())
                .name(student.getName())
                .grade(student.getGrade())
                .school(student.getSchool())
                .academyId(student.getAcademy() != null ? student.getAcademy().getId() : null)
                .academyName(student.getAcademy() != null ? student.getAcademy().getName() : null)
                .classId(student.getAcademyClass() != null ? student.getAcademyClass().getId() : null)
                .className(student.getAcademyClass() != null ? student.getAcademyClass().getName() : null)
                .contactPhone(student.getContactPhone())
                .status(student.getStatus())
                .hideScoresFromStudent(Boolean.TRUE.equals(student.getHideScoresFromStudent()))
                .withdrawnAt(student.getWithdrawnAt())
                .purgeAfter(student.getWithdrawnAt() == null ? null : student.getWithdrawnAt().plusYears(3))
                .createdAt(student.getCreatedAt())
                .updatedAt(student.getUpdatedAt())
                .build();
    }
}
