package com.example.service.notebook;

import com.example.service.notebook.NotebookTypes.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.annotation.PreDestroy;
import org.springframework.core.env.*;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import java.nio.file.Path;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;

/** Authenticated site workflow. Disabled by default; no persistent student photos or solutions. */
@Service
public class HandwrittenSolutionService {
    public record LiveConfig(boolean enabled, boolean ready, boolean preview, String mode,
                             int dailyLimit, int remainingToday, int retentionMinutes, String notice, boolean dailyLimitReached,
                             boolean personalDailyLimitExempt, RenderMode renderMode) {}
    private final NotebookPhotoAi ai;
    private final boolean enabled, preview;
    private boolean serverImages;
    private boolean codeHandwriting;
    private final int dailyLimit;
    private final Clock clock;
    private final NotebookUsageLedger ledger;
    private java.util.function.Predicate<Owner> dailyLimitExempt = owner -> false;
    private final Map<String, Job> jobs = new HashMap<>();
    private final ExecutorService workers = new ThreadPoolExecutor(2, 2, 0, TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(2), r -> {var t = new Thread(r, "notebook-live-worker"); t.setDaemon(true); return t;}, new ThreadPoolExecutor.AbortPolicy());
    private final ScheduledExecutorService cleaner = Executors.newSingleThreadScheduledExecutor(r -> {var t = new Thread(r, "notebook-live-cleaner"); t.setDaemon(true); return t;});

    @org.springframework.beans.factory.annotation.Autowired
    public HandwrittenSolutionService(NotebookPhotoAi ai, ObjectMapper mapper, Environment env, NotebookDailyLimitPolicy policy) {
        this(ai, mapper, env);
        this.dailyLimitExempt = policy::exempt;
    }
    public HandwrittenSolutionService(NotebookPhotoAi ai, ObjectMapper mapper, Environment env) {
        this(ai, mapper, env.getProperty("app.solution-notebook.live.enabled", Boolean.class, false)
                        && (!env.getProperty("app.solution-notebook.live.preview", Boolean.class, false)
                            || env.acceptsProfiles(Profiles.of("local")) && !env.acceptsProfiles(Profiles.of("prod"))),
                env.getProperty("app.solution-notebook.live.preview", Boolean.class, false),
                env.getProperty("app.solution-notebook.live.usage-dir", ""),
                env.getProperty("app.solution-notebook.live.daily-limit", Integer.class, 3),
                env.getProperty("app.solution-notebook.live.global-daily-limit", Integer.class, 20),
                env.getProperty("app.solution-notebook.live.global-monthly-limit", Integer.class, 200), Clock.systemUTC());
        String renderMode = env.getProperty("app.solution-notebook.live.render-mode", "code-handwriting");
        if (!Set.of("client-handwriting", "server-image", "code-handwriting").contains(renderMode))
            throw new IllegalArgumentException("Invalid notebook render mode");
        this.serverImages = "server-image".equals(renderMode) && !preview;
        this.codeHandwriting = "code-handwriting".equals(renderMode) && !preview;
    }
    HandwrittenSolutionService(NotebookPhotoAi ai, ObjectMapper mapper, boolean enabled, boolean preview,
                               String usageDir, int dailyLimit, int globalDaily, int globalMonthly, Clock clock) {
        if (dailyLimit < 1 || dailyLimit > 10 || globalDaily < 1 || globalDaily > 100 || globalMonthly < 1 || globalMonthly > 2000)
            throw new IllegalArgumentException("Invalid notebook usage limits");
        this.ai = ai; this.enabled = enabled; this.preview = preview; this.dailyLimit = dailyLimit; this.clock = clock;
        this.ledger = new NotebookUsageLedger(usageDir.isBlank() ? null : Path.of(usageDir), mapper, clock, dailyLimit, globalDaily, globalMonthly);
        cleaner.scheduleWithFixedDelay(this::purge, 5, 5, TimeUnit.SECONDS);
    }
    public synchronized LiveConfig configuration(Owner owner) {
        purge();
        boolean exempt = validOwner(owner) && dailyLimitExempt.test(owner);
        String notice = preview ? "로컬 화면 검증용 가짜 응답입니다. 실제 사진 판독·유료 AI 호출은 하지 않습니다."
                : serverImages
                    ? "문제 사진과 문제·풀이 텍스트를 OpenAI로 전송해 읽고 검토합니다. 검증된 풀이와 선생님 필체 참고 자료로 이미지를 만들고, 생성 이미지의 수식과 그림을 다시 검토합니다. 이름·얼굴·연락처 없이 한 문제만 담아주세요. AI 해설에는 오류가 있을 수 있어요."
                    : "문제 사진과 문제·풀이 텍스트를 OpenAI로 전송해 읽고 검토합니다. 손글씨 이미지는 이 기기에서 조합합니다. 이름·얼굴·연락처 없이 한 문제만 담아주세요. AI 해설에는 오류가 있을 수 있어요.";
        RenderMode renderMode = serverImages ? RenderMode.SERVER_IMAGE : RenderMode.CLIENT_HANDWRITING;
        if (!enabled) return new LiveConfig(false, false, false, "live", dailyLimit, 0, 10, "손글씨 풀이를 준비하고 있어요. 준비된 샘플을 먼저 볼 수 있습니다.", false, exempt, renderMode);
        if (!validOwner(owner) || !providerReady()) return new LiveConfig(true, false, preview, "live", dailyLimit, 0, 10, "지금은 풀이를 준비 중입니다. 잠시 후 다시 이용해주세요.", false, exempt, renderMode);
        try {
            var q = ledger.quota(account(owner), exempt);
            return new LiveConfig(true, q.available(), preview, "live", dailyLimit, q.remainingToday(), 10,
                    q.available() ? notice : !exempt && q.remainingToday() == 0 ? "오늘 질문 " + dailyLimit + "번을 모두 사용했어요. 밤 12시(한국 시간)에 횟수가 초기화되면 다시 질문할 수 있어요." : "현재 서비스 이용 한도에 도달했어요. 나중에 다시 이용해주세요.", !exempt && q.remainingToday() == 0, exempt, renderMode);
        } catch (ResponseStatusException e) {return new LiveConfig(true, false, preview, "live", dailyLimit, 0, 10, "지금은 이용 횟수를 확인할 수 없어 요청을 중단했어요. 잠시 후 다시 이용해주세요.", false, exempt, renderMode);}
    }
    public synchronized void requireReady(Owner owner) {
        LiveConfig config = configuration(owner);
        if (!config.enabled() || !validOwner(owner) || !providerReady()) throw error(HttpStatus.SERVICE_UNAVAILABLE, config.notice());
        // Re-read persistent counters; capacity and quota are checked again immediately before reserving.
        var q = ledger.quota(account(owner), config.personalDailyLimitExempt());
        if (!q.available()) throw error(HttpStatus.TOO_MANY_REQUESTS, config.notice());
    }
    public synchronized JobView start(Owner owner, byte[] bytes, int rotation) {
        requireReady(owner); purge();
        if (jobs.size() >= 32) throw error(HttpStatus.SERVICE_UNAVAILABLE, "풀이 결과를 정리 중입니다. 잠시 후 다시 시도해주세요.");
        if (jobs.values().stream().anyMatch(j -> account(j.owner).equals(account(owner)) && !terminal(j.state)))
            throw error(HttpStatus.CONFLICT, "이미 진행 중인 풀이가 있어요. 완료하거나 취소한 뒤 다시 시도해주세요.");
        if (jobs.values().stream().filter(j -> !terminal(j.state)).count() >= 2)
            throw error(HttpStatus.SERVICE_UNAVAILABLE, "다른 풀이를 처리 중입니다. 잠시 후 다시 시도해주세요.");
        byte[] photo = NotebookPhotoCodec.photo(bytes, rotation);
        try {ledger.reserve(account(owner), dailyLimitExempt.test(owner));} catch (RuntimeException e) {Arrays.fill(photo, (byte)0); throw e;}
        var job = new Job(UUID.randomUUID().toString(), owner, clock.instant().plusSeconds(600), photo);
        jobs.put(job.id, job);
        try {job.task = workers.submit(() -> run(job));}
        catch (RejectedExecutionException e) {jobs.remove(job.id); clear(job); throw error(HttpStatus.SERVICE_UNAVAILABLE, "처리 대기열이 가득 차 요청하지 못했어요. 잠시 후 다시 시도해주세요.");}
        return view(job);
    }
    private void run(Job job) {
        try {
            if (!stage(job, State.READING)) return;
            var draft = ai.solve(job.photo);
            synchronized (this) {if (!alive(job)) return; job.question = draft.question();}
            if (!stage(job, State.VERIFYING)) return;
            var mathReport = ai.verifyMathReport(job.photo, draft);
            if (mathReport == null || mathReport.stage() != NotebookVerification.Stage.MATH)
                mathReport = NotebookVerification.empty(NotebookVerification.Stage.MATH, NotebookVerification.Verdict.INVALID_RESPONSE);
            synchronized (this) {if (!alive(job)) return; job.verification = mathReport;}
            if (!mathReport.passed()) {
                synchronized (this) {if (alive(job)) {job.state = State.FAILED; job.message = "문제와 풀이의 수학 검증을 통과하지 못했어요. 아래 검증 내용을 확인해주세요.";}}
                return;
            }
            synchronized (this) {
                if (!alive(job)) return;
                job.solution = draft.solution();
                job.verified = false; // Legacy flag refers only to a server-verified image.
            }
            if (codeHandwriting) {
                NotebookDrawing.validate(draft.solution());
                if (NotebookDiagramPolicy.requiresDrawing(draft)
                        && (draft.solution().drawings() == null || draft.solution().drawings().isEmpty())) {
                    synchronized (this) {
                        if (!alive(job)) return;
                        job.state = State.REVIEW_REQUIRED;
                        job.verification = new NotebookVerification.Report(NotebookVerification.Stage.IMAGE,
                                NotebookVerification.Verdict.MISMATCH, List.of(new NotebookVerification.Issue(
                                NotebookVerification.Category.DIAGRAM, "코드 그림 데이터", "검증된 도형·화살표·라벨", "",
                                "설명에 필요한 그림의 좌표와 라벨이 없어 이미지 조합을 중단했습니다.")));
                        job.message = "그림 데이터를 확인하지 못해 검증된 풀이 텍스트를 먼저 제공합니다.";
                    }
                    return;
                }
            }
            if (serverImages) {
                var missingPlan = NotebookDiagramPolicy.missingPlanReport(draft);
                if (missingPlan != null) {
                    synchronized (this) {
                        if (!alive(job)) return;
                        job.state = State.REVIEW_REQUIRED;
                        job.verification = missingPlan;
                        job.message = "설명에 필요한 그림 계획이 없어 검증된 풀이 텍스트를 먼저 제공합니다. 아래 검증 내용을 확인해주세요.";
                    }
                    return;
                }
                renderVerifiedImage(job, draft);
                return;
            }
            synchronized (this) {
                if (!alive(job)) return;
                job.state = State.SUCCEEDED;
                job.message = preview ? "로컬 검증용 가짜 결과입니다. 실제 사진을 분석한 해설이 아닙니다."
                        : "수학 검증을 통과한 풀이 텍스트입니다. AI 풀이에는 오류가 있을 수 있으니 확인해주세요.";
            }
        } catch (Exception e) {
            synchronized (this) {if (alive(job)) {
                job.state = job.solution == null ? State.FAILED : State.REVIEW_REQUIRED;
                job.message = job.solution == null ? "풀이를 완성하지 못했어요. 잠시 후 다시 이용해주세요."
                        : "풀이 처리 중 문제가 발생했어요. 검토한 텍스트가 있으면 먼저 제공합니다.";
            }}
        } finally {Arrays.fill(job.photo, (byte)0);}
    }
    private void renderVerifiedImage(Job job, NotebookPhotoAi.Draft draft) {
        byte[] candidate = null;
        try {
            if (!stage(job, State.RENDERING)) return;
            candidate = ai.render(draft);
            if (!stage(job, State.CHECKING_IMAGE)) return;
            var report = ai.verifyImageReport(candidate, draft);
            if (report == null || report.stage() != NotebookVerification.Stage.IMAGE)
                report = NotebookVerification.empty(NotebookVerification.Stage.IMAGE, NotebookVerification.Verdict.INVALID_RESPONSE);
            synchronized (this) {
                if (!alive(job)) return;
                job.verification = report;
                if (!report.passed()) {
                    job.state = State.REVIEW_REQUIRED;
                    job.message = "손글씨 이미지의 수식이나 필요한 그림을 확인하지 못해 검증된 풀이 텍스트를 먼저 제공합니다. 아래 검증 내용을 확인해주세요.";
                    return;
                }
                job.image = candidate.clone();
                job.verified = true;
                job.state = State.SUCCEEDED;
                job.message = "선생님 필체를 참고한 손글씨 해설입니다. 생성 이미지의 수식과 그림을 검토했지만 AI 해설에는 오류가 있을 수 있어요.";
            }
        } finally {if (candidate != null) Arrays.fill(candidate, (byte)0);}
    }
    private boolean providerReady() {return ai.ready() && (!serverImages || ai.imageReady());}
    public synchronized JobView status(Owner owner, String id) {return view(find(owner, id));}
    public synchronized byte[] image(Owner owner, String id) {
        var job = find(owner, id);
        if (job.state != State.SUCCEEDED || !job.verified || job.image == null) throw error(HttpStatus.CONFLICT, "검토된 이미지가 없습니다.");
        return job.image.clone();
    }
    public synchronized void delete(Owner owner, String id) {var job = find(owner, id); jobs.remove(id); clear(job);}
    private boolean validOwner(Owner o) {return o != null && o.userId() != null && o.academyId() != null
            && ("TEACHER".equals(o.role()) || "STUDENT".equals(o.role()) && o.classId() != null);}
    private static String account(Owner o) {return o.role() + ":" + o.userId();}
    private static boolean terminal(State s) {return s == State.SUCCEEDED || s == State.FAILED || s == State.REVIEW_REQUIRED;}
    private synchronized boolean stage(Job j, State s) {if (!alive(j)) return false; j.state = s; return true;}
    private boolean alive(Job j) {return jobs.get(j.id) == j && clock.instant().isBefore(j.expiresAt);}
    private Job find(Owner o, String id) {purge(); var j = jobs.get(id); if (j == null || !j.owner.equals(o)) throw error(HttpStatus.NOT_FOUND, "작업이 없거나 접근할 수 없습니다. 만료됐다면 다시 시작해주세요."); return j;}
    private JobView view(Job j) {return new JobView(j.id, Kind.SOLUTION, j.state, "live", j.question, List.of(), j.solution, j.verified && j.image != null, j.verified, j.message, j.expiresAt, j.verification, j.state == State.SUCCEEDED ? serverImages ? RenderMode.SERVER_IMAGE : RenderMode.CLIENT_HANDWRITING : RenderMode.NONE);}
    private synchronized void purge() {var expired = jobs.values().stream().filter(j -> !clock.instant().isBefore(j.expiresAt)).toList(); for (var j : expired) {jobs.remove(j.id); clear(j);}}
    private void clear(Job j) {if (j.task != null) j.task.cancel(true); Arrays.fill(j.photo, (byte)0); if (j.image != null) Arrays.fill(j.image, (byte)0);}
    @PreDestroy public synchronized void close() {for (var j : jobs.values()) clear(j); jobs.clear(); workers.shutdownNow(); cleaner.shutdownNow();}
    private static ResponseStatusException error(HttpStatus status, String message) {return new ResponseStatusException(status, message);}
    private static final class Job {
        final String id; final Owner owner; final Instant expiresAt; final byte[] photo;
        Future<?> task; State state = State.QUEUED; String question = "", message = "풀이를 준비하고 있어요."; Solution solution; byte[] image; boolean verified; NotebookVerification.Report verification;
        Job(String id, Owner owner, Instant expiresAt, byte[] photo) {this.id=id; this.owner=owner; this.expiresAt=expiresAt; this.photo=photo;}
    }
}
