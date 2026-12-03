package com.example.repository;
import com.example.entity.PrintNotebookWorker;
import org.springframework.data.jpa.repository.*;
import jakarta.persistence.LockModeType;
import java.util.*;
public interface PrintNotebookWorkerRepository extends JpaRepository<PrintNotebookWorker,String> {
    List<PrintNotebookWorker> findByAcademyIdAndClassId(Long academyId,Long classId);
    @Lock(LockModeType.PESSIMISTIC_WRITE) @Query("select w from PrintNotebookWorker w where w.id=:id")
    Optional<PrintNotebookWorker> locked(String id);
}
