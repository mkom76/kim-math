package com.example.service.printnotebook;

import com.example.entity.*;
import com.example.repository.*;
import com.example.service.AuthorizationService;
import com.example.service.TestService;
import com.example.service.homeworkpdf.ExamPdfTypes.Region;
import com.example.service.homeworkpdf.HomeworkPdfFiles;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.apache.pdfbox.Loader;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import javax.imageio.ImageIO;
import java.io.*;
import java.util.*;
import static com.example.service.printnotebook.PrintTypes.*;

@Service
@RequiredArgsConstructor
class PdfNotebookLink {
    private final ExamPdfImportRepository imports;
    private final ExamPdfQuestionRepository rows;
    private final TestQuestionRepository questions;
    private final StudentSubmissionRepository submissions;
    private final StudentSubmissionDetailRepository details;
    private final TestRepository tests;
    private final TestService testService;
    private final AuthorizationService auth;
    private final HomeworkPdfFiles files;
    private final NotebookLayout layouts;
    private final ObjectMapper mapper;
    private final com.example.service.homeworkpdf.HomeworkTypeCatalog catalog;

    private static ResponseStatusException stale() {
        return new ResponseStatusException(HttpStatus.CONFLICT, "시험 자료나 채점 결과가 변경됐습니다. 다시 불러와 확인해 주세요.");
    }

    private String digest(Object data) {
        try { return PrintFiles.hash(mapper.writeValueAsBytes(data)); }
        catch (IOException e) { throw new IllegalStateException(e); }
    }

    private List<Region> regions(ExamPdfQuestion row) {
        try { return List.of(mapper.readValue(row.getRegionsJson(), Region[].class)); }
        catch (IOException e) { throw stale(); }
    }

    private void authorize(Test test) {
        auth.assertAssistantAssigned(test.getAcademyClass().getId());
        auth.assertCanAccessTest(test);
        auth.assertCanModifyClass(test.getAcademyClass());
    }

    private boolean matches(TestQuestion q, ExamPdfQuestion row) {
        return q != null && row != null && Objects.equals(q.getAnswer(),row.getAnswer())
            && q.getQuestionType().name().equals(row.getFormat())
            && Objects.equals(q.getMultipleAnswers(),row.getMultipleAnswers())
            && Objects.equals(q.getPoints(),row.getPoints());
    }

    private ExamPdfImport registered(Test test, String id) {
        authorize(test);
        var src = imports.findById(id).orElseThrow(PdfNotebookLink::stale);
        if (!"REGISTERED".equals(src.getState()) || src.getTestId()==null
                || !test.getAcademy().getId().equals(src.getAcademyId())
                || !test.getAcademyClass().getId().equals(src.getClassId())) throw stale();
        var other = tests.findById(src.getTestId()).orElseThrow(PdfNotebookLink::stale);
        if (!other.getAcademy().getId().equals(src.getAcademyId())
                || !other.getAcademyClass().getId().equals(src.getClassId())) throw stale();
        authorize(other);
        return src;
    }

    private PdfForm form(ExamPdfImport src, List<TestQuestion> qs, Map<Long,ExamPdfQuestion> base) {
        var other = tests.findById(src.getTestId()).orElseThrow(PdfNotebookLink::stale);
        if (!other.getAcademy().getId().equals(src.getAcademyId())
                || !other.getAcademyClass().getId().equals(src.getClassId())) return null;
        var slots = new HashMap<Long,TestQuestion>();
        for (var q : questions.findByTestIdOrderByNumber(src.getTestId())) slots.put(q.getId(),q);
        var byNumber = new HashMap<String,ExamPdfQuestion>();
        for (var row : rows.findByImportIdOrderByPositionAsc(src.getId())) {
            if (!matches(slots.get(row.getTestQuestionId()),row)
                    || byNumber.put(row.getSourceNumber(),row)!=null) return null;
        }
        if (slots.size()!=qs.size() || byNumber.size()!=qs.size()) return null;
        List<PdfItem> items = new ArrayList<>();
        for (var q : qs) {
            var row = byNumber.get(base.get(q.getId()).getSourceNumber());
            if (!matches(q,row)) return null;
            items.add(new PdfItem(q.getId(),row.getSourceNumber(),regions(row)));
        }
        return new PdfForm(src.getId(),digest(List.of(src.getFileSha256(),src.getVersion(),items)),
                other.getTitle(),src.getPageCount(),src.getQuestionPageCount(),items);
    }

    Map<Long,Integer> packageNumbers(Test test, List<TestQuestion> slots) {
        var source = imports.findByTestIdIn(List.of(test.getId())).stream().findFirst();
        Map<Long,Integer> numbers = new HashMap<>();
        if (source.isEmpty()) {
            for (var q : slots) numbers.put(q.getId(),q.getNumber());
            return numbers;
        }
        var src = registered(test,source.get().getId());
        Map<Long,ExamPdfQuestion> mapped = new HashMap<>();
        for (var row : rows.findByImportIdOrderByPositionAsc(src.getId())) mapped.put(row.getTestQuestionId(),row);
        Set<Integer> unique = new HashSet<>();
        for (var slot : slots) {
            var row = mapped.get(slot.getId());
            if (!matches(slot,row) || !row.getSourceNumber().matches("[1-9][0-9]{0,5}"))
                throw errorNumber();
            int n = Integer.parseInt(row.getSourceNumber());
            if (!unique.add(n)) throw errorNumber();
            numbers.put(slot.getId(),n);
        }
        return numbers;
    }

    private ResponseStatusException errorNumber() {
        return new ResponseStatusException(HttpStatus.CONFLICT,"원본 번호와 HWPX 문항을 대조할 수 없습니다. PDF에서 오답을 연결해 주세요.");
    }

    private record StoredAreas(String fingerprint,String revision,List<NotebookPdf.Pair> pairs) {}

    // Independent of grades, roster, archive toggles and alternate exam question IDs.
    private String fingerprint(ExamPdfImport src, PdfForm form) {
        return digest(List.of(src.getId(),src.getFileSha256(),form.pages(),form.questionPages(),
                form.items().stream().map(PdfItem::source).sorted().toList()));
    }

    private PdfForm ownForm(Test test, ExamPdfImport src) {
        registered(test,src.getId());
        var qs = questions.findByTestIdOrderByNumber(test.getId());
        Map<Long,ExamPdfQuestion> base = new HashMap<>();
        for (var row : rows.findByImportIdOrderByPositionAsc(src.getId()))
            if (base.put(row.getTestQuestionId(),row)!=null) throw stale();
        if (qs.isEmpty() || base.size()!=qs.size() || qs.stream().anyMatch(q->!matches(q,base.get(q.getId()))))
            throw stale();
        return Optional.ofNullable(form(src,qs,base)).orElseThrow(PdfNotebookLink::stale);
    }

    private static void validateSheet(PdfForm form,List<NotebookPdf.Pair> pairs) {
        if (pairs==null || pairs.size()!=form.items().size() || pairs.stream().anyMatch(Objects::isNull)
                || !new HashSet<>(pairs.stream().map(NotebookPdf.Pair::source).toList())
                    .equals(new HashSet<>(form.items().stream().map(PdfItem::source).toList())))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"모든 문항의 원본 번호와 영역을 확인해 주세요.");
        try {
            NotebookPdf.plan(pairs,form.questionPages(),form.pages());
        } catch (IllegalArgumentException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,e.getMessage());
        }
    }

    private StoredAreas stored(ExamPdfImport src,PdfForm form) {
        try {
            byte[] raw=files.readAreas(src.getStorageKey());
            if (raw==null) return null;
            var data=mapper.readValue(raw,StoredAreas.class);
            if (!fingerprint(src,form).equals(data.fingerprint())) return null;
            validateSheet(form,data.pairs());
            return data;
        } catch (IOException e) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,"확정 영역을 읽지 못했습니다.");
        }
    }

    private static NotebookLayout.Area area(NotebookPdf.Clip clip) {
        return new NotebookLayout.Area(clip.bounds(),clip.printedNumber(),true,clip.continuations());
    }

    private static NotebookLayout.Layout geometry(StoredAreas saved) {
        Map<String,NotebookLayout.Area> q=new HashMap<>(), s=new HashMap<>();
        for(var pair:saved.pairs()) {
            q.put(pair.source(),area(pair.question()));
            s.put(pair.source(),area(pair.solution()));
        }
        return new NotebookLayout.Layout(q,s);
    }

    AreaSheet areas(Test test) {
        authorize(test);
        var src=imports.findByTestIdIn(List.of(test.getId())).stream().findFirst().orElseThrow(PdfNotebookLink::stale);
        var form=ownForm(test,src);
        var saved=stored(src,form);
        try {
            var detected=layouts.analyze(original(src),form.questionPages());
            return saved==null ? new AreaSheet(form,null,detected,null)
                    : new AreaSheet(form,saved.revision(),geometry(saved),detected);
        } catch (IOException e) { throw stale(); }
    }

    AreaSheet saveAreas(Test test,AreaUpdate update) {
        authorize(test);
        var src=imports.findLockedByTestId(test.getId()).orElseThrow(PdfNotebookLink::stale);
        if (update==null || !src.getId().equals(update.importId())) throw stale();
        var form=ownForm(test,src);
        var old=stored(src,form);
        if (!form.version().equals(update.version()) || !Objects.equals(old==null?null:old.revision(),update.revision()))
            throw new ResponseStatusException(HttpStatus.CONFLICT,"다른 곳에서 시험지나 영역을 변경했습니다. 다시 불러와 확인해 주세요.");
        if (old!=null && !update.multiRegion() && old.pairs().stream().anyMatch(pair ->
                !pair.question().continuations().isEmpty() || !pair.solution().continuations().isEmpty()))
            throw new ResponseStatusException(HttpStatus.CONFLICT,"여러 영역이 저장되어 있습니다. 새로고침해 주세요.");
        validateSheet(form,update.pairs());
        var saved=new StoredAreas(fingerprint(src,form),UUID.randomUUID().toString(),update.pairs());
        try {
            var detected=layouts.analyze(original(src),form.questionPages());
            files.writeAreas(src.getStorageKey(),mapper.writeValueAsBytes(saved));
            return new AreaSheet(form,saved.revision(),geometry(saved),detected);
        } catch (IOException e) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,"확정 영역을 저장하지 못했습니다.");
        }
    }

    PdfPreview preview(Test test) {
        var data = preview(test,null);
        var results = new HashMap<String,NotebookLayout.Layout>();
        var confirmed = new HashMap<String,String>();
        for (var form : data.forms()) {
            var src = registered(test,form.id());
            var saved=stored(src,form);
            if (saved!=null) {
                results.put(form.id(),geometry(saved));
                confirmed.put(form.id(),saved.revision());
                continue;
            }
            try {
                results.put(form.id(),layouts.analyze(original(src),form.questionPages()));
            } catch (IOException unavailable) {
                // The editor can still report a missing page for this form individually.
            }
        }
        return new PdfPreview(data.revision(),data.forms(),data.errors(),results,confirmed);
    }

    private PdfPreview preview(Test test, Set<String> selected) {
        authorize(test);
        var tid = test.getId();
        var source = imports.findByTestIdIn(List.of(tid)).stream().findFirst().orElseThrow(PdfNotebookLink::stale);
        registered(test,source.getId());
        var qs = questions.findByTestIdOrderByNumber(tid);
        Map<Long,ExamPdfQuestion> base = new HashMap<>();
        for (var row : rows.findByImportIdOrderByPositionAsc(source.getId()))
            if (base.put(row.getTestQuestionId(),row)!=null) throw stale();
        if (qs.isEmpty() || base.size()!=qs.size() || qs.stream().anyMatch(q -> !matches(q,base.get(q.getId())))) throw stale();
        List<PdfForm> forms = new ArrayList<>();
        for (var src : imports.findByAcademyIdAndClassIdAndState(source.getAcademyId(),source.getClassId(),"REGISTERED")) {
            if (selected!=null && !src.getId().equals(source.getId()) && !selected.contains(src.getId())) continue;
            if (!source.getSubjectId().equals(src.getSubjectId()) || src.getTestId()==null
                    || (!tid.equals(src.getTestId()) && src.getArchivedAt()!=null)) continue;
            var form = form(src,qs,base);
            if (form!=null) forms.add(form);
        }
        forms.sort(Comparator.comparing((PdfForm f)->!f.id().equals(source.getId())).thenComparing(PdfForm::id));
        if (forms.isEmpty() || !forms.getFirst().id().equals(source.getId())) throw stale();

        Set<Long> active = new HashSet<>();
        testService.getSubmissionRoster(tid).forEach(r->active.add(r.getStudentId()));
        Map<Long,List<Long>> errors = new TreeMap<>();
        Map<Long,String> revisions = new TreeMap<>();
        var all = submissions.findByTestId(tid);
        var grouped = details.findBySubmissionIdIn(all.stream().map(StudentSubmission::getId).toList())
                .stream().collect(java.util.stream.Collectors.groupingBy(d->d.getSubmission().getId()));
        for (var sub : all) {
            Long sid = sub.getStudent().getId();
            if (!active.contains(sid)) continue;
            var scores = new TreeMap<Long,String>();
            var wrong = new ArrayList<Long>();
            var answers = new HashMap<Long,StudentSubmissionDetail>();
            for (var d : grouped.getOrDefault(sub.getId(),List.of()))
                if (answers.put(d.getQuestion().getId(),d)!=null) throw stale();
            for (var q : qs) {
                var d = answers.get(q.getId());
                Double score = PrintNotebookService.score(q,d);
                if (d!=null) scores.put(q.getId(),digest(Arrays.asList(d.getId(),d.getUpdatedAt(),score,d.getStudentAnswer())));
                if (score==null) continue;
                if (!Double.isFinite(score) || !Double.isFinite(q.getPoints()) || score<0 || score>q.getPoints() || q.getPoints()<=0) throw stale();
                if (score<q.getPoints()) wrong.add(q.getId());
            }
            if (revisions.put(sid,digest(Arrays.asList(sub.getId(),sub.getUpdatedAt(),scores)))!=null) throw stale();
            if (!wrong.isEmpty()) errors.put(sid,wrong);
        }
        return new PdfPreview(digest(List.of(tid,forms.getFirst(),revisions)),forms,errors,Map.of(),Map.of());
    }

    Snapshot prepare(Test test, CreateRequest request) {
        return prepare(test,request,true);
    }

    private Snapshot prepare(Test test, CreateRequest request, boolean creating) {
        var wanted = new HashSet<String>();
        for (var choice : request.students()) {
            if (choice==null || choice.packageId()==null) throw stale();
            wanted.add(choice.packageId());
        }
        var preview = preview(test,wanted);
        var review = request.pdf();
        if (!preview.revision().equals(review.revision()) || review.clips()==null || review.clips().size()>1200) throw stale();
        // An already queued job keeps its own immutable copy, even after a later edit.
        Map<String,StoredAreas> sheets = new HashMap<>();
        if (creating) for (var f:preview.forms()) {
            if (wanted.contains(f.id())) sheets.put(f.id(),stored(registered(test,f.id()),f));
        }
        var selected = new ArrayList<PrintTypes.Student>();
        var names = new HashMap<Long,String>();
        for (var sub : submissions.findByTestId(test.getId())) names.put(sub.getStudent().getId(),sub.getStudent().getName());
        var seen = new HashSet<Long>();
        var used = new LinkedHashSet<Reviewed>();
        var perForm = new HashMap<String,List<NotebookPdf.Pair>>();
        for (var choice : request.students()) {
            if (choice==null || choice.studentId()==null || !seen.add(choice.studentId())) throw stale();
            var ids = preview.errors().get(choice.studentId());
            if (ids==null) throw stale();
            var form = preview.forms().stream().filter(f->f.id().equals(choice.packageId())
                    && f.version().equals(choice.version())).findFirst().orElseThrow(PdfNotebookLink::stale);
            var output = new ArrayList<Question>();
            for (var id : ids) {
                var item = form.items().stream().filter(i->id.equals(i.questionId())).findFirst().orElseThrow();
                var clip = review.clips().stream().filter(c->c!=null && form.id().equals(c.importId())
                        && id.equals(c.questionId())).findFirst().orElseThrow(PdfNotebookLink::stale);
                if (clip.pair()==null || !item.source().equals(clip.pair().source())) throw stale();
                var saved=sheets.get(form.id());
                if (saved!=null && !saved.pairs().contains(clip.pair())) throw stale();
                if (creating && saved==null && item.regions().size()!=1) throw stale();
                if (used.add(clip)) perForm.computeIfAbsent(form.id(),k->new ArrayList<>()).add(clip.pair());
                output.add(new Question(output.size()+1,"graded",null,null,id));
            }
            selected.add(new PrintTypes.Student(choice.studentId().toString(),names.get(choice.studentId()),
                    "submitted",output,form.id(),form.version()));
        }
        if (used.size()!=review.clips().size() || selected.isEmpty()) throw stale();
        for (var form : preview.forms()) {
            if (!perForm.containsKey(form.id())) continue;
            try { NotebookPdf.plan(perForm.get(form.id()),form.questionPages(),form.pages()); }
            catch (IllegalArgumentException e) { throw new ResponseStatusException(HttpStatus.BAD_REQUEST,e.getMessage()); }
        }
        return new Snapshot(2,test.getId(),selected,review);
    }

    void verify(Test test, Snapshot snapshot) {
        var selected = snapshot.students().stream().map(s->new StudentChoice(Long.valueOf(s.student_id()),
                s.package_id(),s.package_version())).toList();
        if (!snapshot.equals(prepare(test,new CreateRequest(null,selected,snapshot.pdf()),false))) throw stale();
    }

    private byte[] original(ExamPdfImport src) throws IOException {
        var bytes = files.read(src.getStorageKey());
        if (!HomeworkPdfFiles.hash(bytes).equals(src.getFileSha256())) throw stale();
        return bytes;
    }

    byte[] page(Test test, String id, int page) throws IOException {
        var src = registered(test,id);
        if (page<1 || page>src.getPageCount()) throw stale();
        try (var doc = Loader.loadPDF(original(src)); var out = new ByteArrayOutputStream()) {
            var image = NotebookPdf.page(doc,page);
            try { ImageIO.write(image,"png",out); return out.toByteArray(); }
            finally { image.flush(); }
        }
    }

    NotebookPdf.Images images(Test test, Snapshot snapshot, int student, int number) throws IOException {
        if (student<0 || student>=snapshot.students().size()) throw stale();
        var s = snapshot.students().get(student);
        if (number<1 || number>s.questions().size()) throw stale();
        var question = s.questions().get(number-1);
        var pair = snapshot.pdf().clips().stream().filter(c->s.package_id().equals(c.importId())
                && question.questionId().equals(c.questionId())).findFirst().orElseThrow(PdfNotebookLink::stale).pair();
        var src = registered(test,s.package_id());
        try (var doc = Loader.loadPDF(original(src))) {
            var row = rows.findByImportIdOrderByPositionAsc(src.getId()).stream()
                    .filter(r -> pair.source().equals(r.getSourceNumber())).findFirst().orElseThrow(PdfNotebookLink::stale);
            var type = row.getConfirmedTypeId()==null ? null : catalog.get(row.getConfirmedTypeId(),src.getSubjectId());
            var title = tests.findById(src.getTestId()).orElseThrow(PdfNotebookLink::stale).getTitle();
            return NotebookPdf.renderPair(doc,src.getQuestionPageCount(),pair,number)
                    .withLayout(title,type==null ? List.of() : type.path());
        }
    }
}
