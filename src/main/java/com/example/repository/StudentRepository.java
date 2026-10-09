package com.example.repository;

import com.example.entity.Student;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import jakarta.persistence.LockModeType;

import java.util.List;
import java.util.Optional;

@Repository
public interface StudentRepository extends JpaRepository<Student, Long> {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select s from Student s where s.id = :id")
    Optional<Student> findLockedById(@Param("id") Long id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select s from Student s where s.accountId = :accountId")
    Optional<Student> findLockedByAccountId(@Param("accountId") Long accountId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select s from Student s where s.id in :ids order by s.id")
    List<Student> findAllLockedById(@Param("ids") List<Long> ids);

    @EntityGraph(attributePaths = {"academy", "academyClass"})
    List<Student> findByAcademy_IdOrderByCreatedAtAscIdAsc(Long academyId);

    Page<Student> findByNameContaining(String name, Pageable pageable);
    List<Student> findAllByOrderByCreatedAtDesc();
    List<Student> findByAcademyClassId(Long classId);
    Optional<Student> findByAccountId(Long accountId);
}
