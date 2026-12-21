package com.example.repository;

import com.example.entity.GuardianContactChange;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface GuardianContactChangeRepository extends JpaRepository<GuardianContactChange, Long> {
    List<GuardianContactChange> findTop10ByStudentIdOrderByIdDesc(Long studentId);
}
