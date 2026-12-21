package com.example.repository;

import com.example.entity.TeacherSmsAccount;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;

public interface TeacherSmsAccountRepository extends JpaRepository<TeacherSmsAccount, Long> {
    Optional<TeacherSmsAccount> findByTeacherId(Long teacherId);

    boolean existsByUserIdIgnoreCaseAndTeacherIdNot(String userId, Long teacherId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select a from TeacherSmsAccount a where a.teacherId = :teacherId")
    Optional<TeacherSmsAccount> findLockedByTeacherId(@Param("teacherId") Long teacherId);
}
