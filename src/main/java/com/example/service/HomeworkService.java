package com.example.service;

import com.example.config.security.TenantContext;
import com.example.dto.HomeworkDto;
import com.example.dto.HomeworkProblemDto;
import com.example.dto.LessonDto;
import com.example.entity.Academy;
import com.example.entity.Homework;
import com.example.entity.HomeworkPdfImport;
import com.example.entity.TeacherAcademyRole;
import com.example.repository.HomeworkPdfQuestionRepository;
import org.springframework.transaction.annotation.Isolation;
import java.time.LocalDateTime;
import java.time.ZoneId;
import com.example.entity.HomeworkProblem;
import com.example.entity.AcademyClass;
import com.example.entity.TextbookProblem;
import com.example.exception.ForbiddenException;
import com.example.repository.AcademyRepository;
import com.example.repository.HomeworkProblemRepository;
import com.example.repository.HomeworkRepository;
import com.example.repository.HomeworkPdfImportRepository;
import com.example.repository.AcademyClassRepository;
import com.example.repository.TextbookProblemRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
@Transactional
public class HomeworkService {
    private final HomeworkRepository homeworkRepository;
    private final HomeworkPdfImportRepository homeworkPdfImportRepository;
    private final AcademyRepository academyRepository;
    private final AcademyClassRepository academyClassRepository;
    private final AuthorizationService authorizationService;
    private final HomeworkProblemRepository homeworkProblemRepository;
    private final TextbookProblemRepository textbookProblemRepository;

    private final HomeworkPdfQuestionRepository pdfQuestions;
    private static final String IN_USE = "수업 배정이나 학생 기록이 있어 삭제할 수 없습니다. 숨기기를 이용해 주세요.";

    public Page<HomeworkDto> getHomeworks(Pageable pageable, boolean archived) {
        var ctx = TenantContext.current();
        if (ctx == null || ctx.academyId() == null) throw new ForbiddenException("학원을 먼저 선택해 주세요.");
        var page = homeworkRepository.findForManagement(archived, pageable);
        if (page.isEmpty()) return page.map(HomeworkDto::from);
        var ids = page.getContent().stream().map(Homework::getId).toList();
        var pdfs = homeworkPdfImportRepository.findByHomeworkIdIn(ids).stream()
                .collect(Collectors.toMap(HomeworkPdfImport::getHomeworkId, item -> item));
        Set<Long> unused = pdfs.isEmpty() ? Set.of() : Set.copyOf(homeworkRepository.findUnreferencedIds(pdfs.keySet()));
        return page.map(homework -> {
            var dto = HomeworkDto.from(homework);
            var pdf = pdfs.get(homework.getId());
            if (pdf != null) {
                dto.setPdfImportId(pdf.getId());
                dto.setArchived(pdf.getArchivedAt() != null);
                boolean canManage = ctx.role() != TeacherAcademyRole.ASSISTANT
                        && authorizationService.canAccessClass(homework.getAcademyClass());
                dto.setPdfManageable(canManage);
                if (!canManage) return dto;
                dto.setPdfDeletable(unused.contains(homework.getId()) && !dto.isArchived());
                if (!dto.isPdfDeletable()) dto.setPdfDeletionBlockedReason(dto.isArchived()
                        ? "다시 표시한 뒤 삭제할 수 있습니다." : IN_USE);
            }
            return dto;
        });
    }

    public HomeworkDto createHomework(HomeworkDto dto) {
        TenantContext.Context ctx = TenantContext.current();
        if (ctx == null) {
            throw new ForbiddenException("인증 컨텍스트가 없습니다");
        }
        if (dto.getAcademyId() != null && !dto.getAcademyId().equals(ctx.academyId())) {
            throw new ForbiddenException("활성 학원과 다른 학원에 숙제를 생성할 수 없습니다");
        }

        Academy academy = academyRepository.findById(ctx.academyId())
                .orElseThrow(() -> new RuntimeException("Academy not found"));
        AcademyClass academyClass = academyClassRepository.findById(dto.getClassId())
                .orElseThrow(() -> new RuntimeException("Class not found"));
        authorizationService.assertCanModifyClass(academyClass);
        AcademyClassPolicy.assertActive(academyClass);

        Homework homework = Homework.builder()
                .title(dto.getTitle())
                .questionCount(dto.getQuestionCount())
                .memo(dto.getMemo())
                .dueDate(dto.getDueDate())
                .academy(academy)
                .academyClass(academyClass)
                .lesson(null)  // Lesson will be attached later via LessonService
                .build();

        homework = homeworkRepository.save(homework);
        return HomeworkDto.from(homework);
    }

    public HomeworkDto updateHomework(Long id, HomeworkDto dto) {
        Homework homework = homeworkRepository.findById(id)
                .orElseThrow(() -> new RuntimeException("Homework not found"));
        authorizationService.assertCanAccessHomework(homework);
        if (homeworkPdfImportRepository.existsByHomeworkId(id)) {
            if (!java.util.Objects.equals(homework.getQuestionCount(), dto.getQuestionCount())) {
                throw new IllegalArgumentException("PDF 숙제의 문항 수는 변경할 수 없습니다. 다른 구성은 새 숙제로 등록해 주세요.");
            }
            if (dto.getClassId() != null && !dto.getClassId().equals(homework.getAcademyClass().getId())) {
                throw new IllegalArgumentException("PDF 숙제의 관리 반은 변경할 수 없습니다. 수업 배정으로 다른 반과 공유해 주세요.");
            }
        }

        if (dto.getAcademyId() != null && !dto.getAcademyId().equals(homework.getAcademy().getId())) {
            throw new ForbiddenException("숙제를 다른 학원으로 이동할 수 없습니다");
        }
        if (!homework.getLessons().isEmpty() && dto.getClassId() != null
                && !dto.getClassId().equals(homework.getAcademyClass().getId())) {
            throw new IllegalArgumentException("수업에 배정된 숙제의 관리 반은 변경할 수 없습니다");
        }

        homework.setTitle(dto.getTitle());
        homework.setQuestionCount(dto.getQuestionCount());
        homework.setMemo(dto.getMemo());
        homework.setDueDate(dto.getDueDate());

        if (dto.getAcademyId() != null && !dto.getAcademyId().equals(homework.getAcademy().getId())) {
            Academy academy = academyRepository.findById(dto.getAcademyId())
                    .orElseThrow(() -> new RuntimeException("Academy not found"));
            homework.setAcademy(academy);
        }

        if (dto.getClassId() != null && !dto.getClassId().equals(homework.getAcademyClass().getId())) {
            AcademyClass academyClass = academyClassRepository.findById(dto.getClassId())
                    .orElseThrow(() -> new RuntimeException("Class not found"));
            authorizationService.assertCanModifyClass(academyClass);
            AcademyClassPolicy.assertActive(academyClass);
            homework.setAcademyClass(academyClass);
        }

        homework = homeworkRepository.save(homework);
        return HomeworkDto.from(homework);
    }

    @Transactional(readOnly = true)
    public List<HomeworkProblemDto> getProblems(Long homeworkId) {
        Homework homework = homeworkRepository.findById(homeworkId)
                .orElseThrow(() -> new RuntimeException("Homework not found"));
        authorizationService.assertCanAccessHomework(homework);
        return homeworkProblemRepository.findByHomeworkIdOrderByPositionAsc(homeworkId).stream()
                .map(HomeworkProblemDto::from)
                .collect(Collectors.toList());
    }

    /**
     * 숙제의 문제 구성을 일괄 교체. 기존 행 전체 삭제 후 입력 순서대로 position 1..N 부여.
     * items의 textbookProblemId가 null이면 수동 슬롯으로 저장.
     */
    public List<HomeworkProblemDto> replaceProblems(Long homeworkId, List<ReplaceProblemItem> items) {
        Homework homework = homeworkRepository.findById(homeworkId)
                .orElseThrow(() -> new RuntimeException("Homework not found"));
        authorizationService.assertCanAccessHomework(homework);
        if (homeworkPdfImportRepository.existsByHomeworkId(homeworkId)) {
            throw new IllegalArgumentException("PDF 숙제의 문항 순서는 고정됩니다. 다른 구성은 새 숙제로 등록해 주세요.");
        }

        TenantContext.Context ctx = TenantContext.current();
        Long teacherId = ctx != null ? ctx.teacherId() : null;

        Set<Long> retainedProblemIds = homeworkProblemRepository.findByHomeworkIdOrderByPositionAsc(homeworkId)
                .stream().map(HomeworkProblem::getTextbookProblem).filter(java.util.Objects::nonNull)
                .map(TextbookProblem::getId).collect(Collectors.toSet());

        List<HomeworkProblem> toSave = new ArrayList<>();
        for (int i = 0; i < items.size(); i++) {
            ReplaceProblemItem item = items.get(i);
            TextbookProblem tp = null;
            if (item.textbookProblemId() != null) {
                tp = textbookProblemRepository.findById(item.textbookProblemId())
                        .orElseThrow(() -> new ForbiddenException("교재 문제를 찾을 수 없습니다"));
                if (!retainedProblemIds.contains(tp.getId()) && (tp.getTextbook() == null
                        || teacherId == null
                        || !teacherId.equals(tp.getTextbook().getOwnerTeacherId()))) {
                    throw new ForbiddenException("본인의 교재 문제만 사용할 수 있습니다");
                }
            }
            toSave.add(HomeworkProblem.builder()
                    .homework(homework)
                    .textbookProblem(tp)
                    .position(i + 1)
                    .build());
        }
        homeworkProblemRepository.deleteByHomeworkId(homeworkId);
        homeworkProblemRepository.flush();
        List<HomeworkProblem> saved = homeworkProblemRepository.saveAll(toSave);

        // questionCount 자동 동기화
        homework.setQuestionCount(saved.size());
        homeworkRepository.save(homework);

        return saved.stream().map(HomeworkProblemDto::from).collect(Collectors.toList());
    }

    public record ReplaceProblemItem(Long textbookProblemId) {}

    private Homework lockForModification(Long id) {
        var homework = homeworkRepository.findLockedById(id)
                .orElseThrow(() -> new ForbiddenException("접근 가능한 숙제를 찾을 수 없습니다."));
        authorizationService.assertCanAccessHomework(homework);
        authorizationService.assertCanModifyClass(homework.getAcademyClass());
        return homework;
    }

    private void checkRegistered(HomeworkPdfImport pdf) {
        authorizationService.assertNotAssistant();
        if (!"REGISTERED".equals(pdf.getState())) throw new IllegalArgumentException("등록된 PDF 숙제가 아닙니다.");
    }

    public void setArchived(Long id, boolean archived) {
        lockForModification(id);
        var pdf = homeworkPdfImportRepository.findLockedByHomeworkId(id)
                .orElseThrow(() -> new IllegalArgumentException("PDF 숙제만 숨길 수 있습니다."));
        checkRegistered(pdf);
        if ((pdf.getArchivedAt() != null) == archived) return;
        var now = LocalDateTime.now(ZoneId.of("Asia/Seoul"));
        pdf.setArchivedAt(archived ? now : null);
        pdf.setUpdatedAt(now);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void deleteHomework(Long id) {
        Homework homework = lockForModification(id);
        var pdf = homeworkPdfImportRepository.findLockedByHomeworkId(id);
        if (pdf.isPresent()) {
            deletePdf(id, pdf.get());
            return;
        }
        if (!homework.getLessons().isEmpty()) {
            throw new IllegalArgumentException("수업에 배정된 숙제는 모든 수업에서 연결을 해제한 뒤 삭제해주세요");
        }
        homeworkRepository.delete(homework);
    }

    private void deletePdf(Long id, HomeworkPdfImport pdf) {
        checkRegistered(pdf);
        if (pdf.getArchivedAt() != null) throw new IllegalArgumentException("다시 표시한 뒤 삭제해 주세요.");
        if (homeworkRepository.findUnreferencedIds(List.of(id)).isEmpty()) throw new IllegalArgumentException(IN_USE);
        // Only the committed cancellation makes the private file eligible for scheduled cleanup.
        var now = LocalDateTime.now(ZoneId.of("Asia/Seoul"));
        pdf.setHomeworkId(null);
        pdf.setState("CANCELLED");
        pdf.setUpdatedAt(now);
        pdf.setExpiresAt(now);
        homeworkPdfImportRepository.flush();
        pdfQuestions.deleteDraftRows(pdf.getId());
        homeworkProblemRepository.deleteByHomeworkId(id);
        homeworkProblemRepository.flush();
        if (homeworkRepository.deleteUnlinked(id) != 1) throw new IllegalArgumentException(IN_USE);
    }

    @Transactional(readOnly = true)
    public List<LessonDto> getAssignedLessons(Long id) {
        Homework homework = homeworkRepository.findById(id)
                .orElseThrow(() -> new IllegalArgumentException("숙제를 찾을 수 없습니다"));
        authorizationService.assertCanAccessHomework(homework);
        return homework.getLessons().stream()
                .filter(lesson -> authorizationService.canAccessClass(lesson.getAcademyClass()))
                .map(LessonDto::from).toList();
    }

    public java.util.List<HomeworkDto> getUnattachedHomeworks(Long academyId, Long classId) {
        authorizationService.assertCanAccess(academyId, classId);
        return homeworkRepository.findAvailableByAcademyId(academyId)
                .stream()
                .map(HomeworkDto::from)
                .collect(java.util.stream.Collectors.toList());
    }
}
