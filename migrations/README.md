# Migrations Runbook

이 디렉토리의 SQL은 운영자가 직접 실행하는 일회성 마이그레이션입니다. 자동 마이그레이션 도구(예: Flyway, Liquibase)는 사용하지 않습니다.

## 2026-09-20: 학생 계정 통합 감사 이력

반별로 따로 생성했던 중복 학생 ID를 한 대표 학생 ID로 통합할 때, 삭제된 원본 ID와
대표 ID의 매핑을 남기는 `student_account_merges` 테이블을 추가합니다. 개인정보를 중복
저장하지 않고 ID, 실행 관리자, 실행 시각만 보관합니다.

운영 환경은 `ddl-auto: validate`이므로 **학생 계정 통합 코드 배포 전에** 적용해야 합니다.

```bash
mysql -u root -p academy < migrations/2026-09-20-01-add-student-account-merges.sql
```

적용 후 확인:

```sql
SHOW CREATE TABLE student_account_merges \G
SHOW INDEX FROM student_account_merges;
```

실제 계정 통합을 한 뒤에는 롤백 SQL만으로 삭제된 학생 계정과 이동된 학습 기록을
복원할 수 없습니다. 통합 실행 전 DB 백업을 만들고, 테이블 롤백은 통합 이력이 전혀
없을 때만 실행합니다.

```bash
mysql -u root -p academy < migrations/2026-09-20-01-add-student-account-merges_rollback.sql
```

## 2026-08-29: 학생-반 다중 소속

학생 계정과 반 소속을 분리하는 `student_class_enrollments` 테이블을 추가합니다.
기존 `students.class_id`는 전환 기간의 호환 컬럼으로 유지하며, 기존 학생은 반이
운영 중이면 `ACTIVE`, 종강했으면 `COMPLETED` 상태로 백필됩니다.

운영 코드 배포 전에 적용하고, 파일 마지막의 검증 쿼리 두 결과가 모두 `0`인지 확인합니다.

```bash
mysql -u root -p academy < migrations/2026-08-29-01-add-student-class-enrollments.sql
```

적용 후 추가 확인:

```sql
SHOW CREATE TABLE student_class_enrollments \G
SELECT status, COUNT(*) FROM student_class_enrollments GROUP BY status;
```

롤백은 다중 반 소속과 이력 데이터가 아직 필요 없을 때만 실행합니다.

```bash
mysql -u root -p academy < migrations/2026-08-29-01-add-student-class-enrollments_rollback.sql
```

## 2026-08-22: 학생 카카오 가입 및 본인 동의

학생 명부와 공통 계정을 연결하고 학생 본인의 가입 동의 증적을 기존 보호자 동의와 구분해 저장합니다.
아래 SQL은 공통 계정 마이그레이션(`2026-08-22-01`) 적용 후 실행합니다.

```bash
mysql -u root -p academy < migrations/2026-08-22-02-add-student-kakao-signup.sql
```

롤백은 학생 카카오 가입을 시작하기 전에만 수행합니다.

```bash
mysql -u root -p academy < migrations/2026-08-22-02-add-student-kakao-signup_rollback.sql
```

## 2026-08-22: 보호자 초대 및 학생 열람 연결

공통 계정과 학생 카카오 가입 DDL(`2026-08-22-01`, `2026-08-22-02`)을 적용한 뒤
`guardian_invitations`, `student_guardian_links`, `account_consents`를 생성합니다.

```bash
mysql -u root -p academy < migrations/2026-08-22-03-add-guardian-access.sql
```

이번 카카오·다중 반 통합 작업에서는 이 SQL을 실행하지 않습니다. 배포 전 전체
확인 목록은 [통합 작업 문서](../docs/kakao-multi-class-integration.md)에 있습니다.

## 2026-08-22: 공통 계정 및 카카오 로그인 연결

학생·보호자·교사 로그인 주체를 공통 계정으로 확장할 기반 테이블과 교사의 카카오 연결 컬럼을 추가합니다.
운영 환경은 `ddl-auto: validate`이므로 **코드 배포 전에** 적용해야 합니다.

```bash
mysql -u root -p academy < migrations/2026-08-22-01-add-accounts-kakao.sql
```

적용 후 `SHOW CREATE TABLE accounts`, `oauth_identities`, `account_personas`, `teachers`를 확인합니다.
롤백은 카카오 계정 연결을 시작하기 전에만 아래 파일로 수행합니다.

```bash
mysql -u root -p academy < migrations/2026-08-22-01-add-accounts-kakao_rollback.sql
```

## 2026-08-24: 시험 미입력 답안 허용

학생이 답하지 않은 문항을 `student_submission_details.student_answer = NULL`로 저장하고
자동채점 문항에서 오답으로 처리할 수 있도록 해당 컬럼의 `NOT NULL` 제약을 제거합니다.
운영 코드 배포 전에 적용합니다.

```bash
mysql -u root -p academy < migrations/2026-08-24-01-allow-null-student-answers.sql
```

적용 후 확인:

```sql
SHOW COLUMNS FROM student_submission_details LIKE 'student_answer';
```

롤백 SQL은 기존 `NULL` 답안을 빈 문자열로 바꾼 뒤 `NOT NULL` 제약을 복원합니다.

```bash
mysql -u root -p academy < migrations/2026-08-24-01-allow-null-student-answers_rollback.sql
```

## 2026-08-22: 반 종강 상태와 시험 객관식 복수정답

학생·수업·성적 이력을 삭제하지 않고 반을 종강 처리할 수 있도록
`academy_classes.ended_at`을 추가합니다. 객관식 문항에서 여러 보기를 하나의 정답
집합으로 채점할 수 있도록 `test_questions.multiple_answers`도 추가합니다.

운영 환경은 `ddl-auto: validate`이므로 **코드 배포 전에 두 파일을 순서대로** 적용해야 합니다.

```bash
mysql -u root -p academy < migrations/2026-08-22-01-add-class-ended-at.sql
mysql -u root -p academy < migrations/2026-08-22-02-add-test-question-multiple-answers.sql
```

적용 후 확인:

```sql
SHOW COLUMNS FROM academy_classes LIKE 'ended_at';
SHOW COLUMNS FROM test_questions LIKE 'multiple_answers';
SELECT COUNT(*) AS unexpected_multiple_answers
FROM test_questions
WHERE multiple_answers NOT IN (0, 1) OR multiple_answers IS NULL;
```

롤백은 기능 사용 데이터가 더는 필요 없을 때만 역순으로 수행합니다. 종강 상태와 복수정답
설정을 보존해야 한다면 먼저 해당 컬럼을 별도 백업합니다.

```bash
mysql -u root -p academy < migrations/2026-08-22-02-add-test-question-multiple-answers_rollback.sql
mysql -u root -p academy < migrations/2026-08-22-01-add-class-ended-at_rollback.sql
```

## 2026-08-16: 학생 새 UI 의견 테이블

새 학생 UI에서 보낸 만족도, 불편 유형, 자유 의견과 화면·기기 메타데이터를 저장합니다.
운영 환경은 `ddl-auto: validate`이므로 **코드 배포 전에** 적용해야 합니다.

```bash
mysql -u root -p academy < migrations/2026-08-16-01-add-student-ui-feedback.sql
```

적용 후 `SHOW CREATE TABLE student_ui_feedback \G`로 두 외래 키와 학생/학원별 인덱스를
확인합니다. 롤백은 아직 수집된 의견을 보존할 필요가 없을 때만 아래 파일로 수행합니다.

```bash
mysql -u root -p academy < migrations/2026-08-16-01-add-student-ui-feedback_rollback.sql
```

## 2026-08-10: 시험 문항 수학 유형 스냅샷

시험 문항이 교재의 `topic`을 실시간 참조하지 않고 출제 시점 값을 독립 보관하도록
`test_questions.topic`, `topic_l1..topic_l5`를 추가합니다. 기존 교재 연결 문항은 현재
교재 유형으로 백필됩니다.

운영 환경은 `ddl-auto: validate`이므로 **코드 배포 전에** 적용해야 합니다.

```bash
mysql -u root -p academy < migrations/2026-08-10-01-add-test-question-topic-snapshot.sql
```

적용 후 확인:

```sql
SELECT COUNT(*) AS missing_snapshot
FROM test_questions tq
JOIN textbook_problems tp ON tp.id = tq.textbook_problem_id
WHERE tp.topic IS NOT NULL AND tp.topic <> '' AND tq.topic IS NULL;
```

결과가 `0`이어야 합니다. 롤백 SQL은 새 컬럼과 시험에서 수정한 유형 값을 삭제하므로,
운영 데이터 입력이 시작된 뒤에는 DB 백업을 복원하는 방식을 우선합니다.

## 2026-08-08: 학생 알림함 테이블

학생별 알림 목록, 읽음 상태, 이동 경로를 저장하는 `student_notifications` 테이블을
생성합니다. 동일 이벤트의 중복 생성을 막는 `(student_id, source_key)` 고유 인덱스와
알림함/미확인 조회 인덱스를 포함합니다. 운영 환경은 `ddl-auto: validate`이므로
**알림 기능이 포함된 코드 배포 전에** 적용해야 합니다.

```bash
mysql -u root -p academy < migrations/2026-08-08-01-add-student-notifications.sql
```

적용 후 확인:

```sql
SHOW CREATE TABLE student_notifications \G
SHOW INDEX FROM student_notifications;
```

롤백은 아직 보존할 알림이 없을 때만 수행합니다.

```bash
mysql -u root -p academy < migrations/2026-08-08-01-add-student-notifications_rollback.sql
```

## 2026-04-11: 선생님/학원 격리 마이그레이션

### 배경

선생님/학원 단위 멀티테넌트 격리 도입. 학원 어드민은 자기 학원 전체, 일반 선생님은 자기가 owner인 반만 접근. 한 선생님이 여러 학원에 소속될 수 있음.

설계 문서: `docs/plans/2026-04-11-teacher-isolation-design.md`
구현 계획: `docs/plans/2026-04-11-teacher-isolation-implementation.md`

### 전체 적용 순서

```
[Phase 1] 스키마 추가     ─ 코드 배포 전
[Phase 2] 데이터 백필     ─ Phase 1 직후
[Phase 3] 코드 배포       ─ Phase 2 직후 (브랜치 머지)
[Phase 4] NOT NULL 강화   ─ Phase 3 안정화 후 (수일~1주)
```

각 Phase는 독립 배포 가능. 롤백 가능 시점도 Phase 단위.

---

### Phase 1: 스키마 추가

**파일**: `2026-04-11-01-add-teacher-academies.sql`

```bash
mysql -u root -p academy < migrations/2026-04-11-01-add-teacher-academies.sql
```

이 단계까지는 코드가 새 컬럼/테이블을 사용하지 않으므로 안전.

**검증** (검증 쿼리는 이 시점에서는 모두 0행이 정상이 아님 — 백필 후에 의미 있음):
```sql
DESCRIBE teacher_academies;
SHOW CREATE TABLE academy_classes \G  -- owner_teacher_id 컬럼 확인
```

**롤백**:
```sql
DROP TABLE IF EXISTS teacher_academies;
ALTER TABLE academy_classes DROP FOREIGN KEY fk_class_owner;
ALTER TABLE academy_classes DROP COLUMN owner_teacher_id;
```

⚠ **주의**: 이 마이그레이션은 ONE-SHOT입니다. 부분 실패 시 위 cleanup 블록을 먼저 실행한 후 재시도.

---

### Phase 2: 데이터 백필

**파일**: `2026-04-11-02-backfill-memberships.sql`

**사전 작업**: 파일을 열어 `@seedAdminTeacherId`를 어드민으로 승격할 선생님의 ID로 변경.

```bash
# 1. 어드민 후보 확인
mysql -u root -p academy -e "SELECT id, name, username FROM teachers ORDER BY id;"

# 2. 파일 편집
# 예: SET @seedAdminTeacherId = 7;  -- 김원장 선생님

# 3. 적용
mysql -u root -p academy < migrations/2026-04-11-02-backfill-memberships.sql
```

이 마이그레이션은:
- 모든 (선생님 × 학원) 조합으로 멤버십 row 생성
- `@seedAdminTeacherId`로 지정된 선생님은 모든 학원에서 `ACADEMY_ADMIN`, 나머지는 `TEACHER`
- 모든 기존 반의 `owner_teacher_id`를 어드민으로 일괄 지정

배포 후 어드민이 로그인하여 반의 owner를 적절한 선생님에게 재지정해야 함 (어드민 UI: `/admin/class-owners`).

**검증**:
```bash
mysql -u root -p academy < migrations/2026-04-11-validation-queries.sql
```
6개 쿼리 모두 0행 반환이 정상. 0행이 아니면 해당 항목 정리 후 진행.

**롤백**:
```sql
TRUNCATE teacher_academies;
UPDATE academy_classes SET owner_teacher_id = NULL;
```

---

### Phase 3: 코드 배포

`feature/teacher-isolation` 브랜치를 `main`에 머지하고 배포.

이 시점부터 격리가 실제로 동작:
- 선생님 로그인 시 멤버십 응답
- 헤더의 학원 드롭다운으로 컨텍스트 전환
- 어드민은 `/admin/teachers`, `/admin/class-owners` 사용 가능
- 일반 선생님은 자기가 owner인 반의 데이터만 노출

**배포 직전 체크**:
- [ ] Phase 1, 2 적용 완료
- [ ] 검증 쿼리 6개 모두 0행
- [ ] 어드민으로 로그인 가능 확인 (스테이징)

**롤백**: 코드 revert. 스키마는 그대로 둬도 무해.

---

### Phase 4: NOT NULL 강화

**파일**: `2026-04-11-03-enforce-not-null.sql`

Phase 3 배포 후 며칠~1주 정도 운영해 새 데이터가 안정적으로 owner를 가지는지 확인한 다음 적용.

**사전 체크 (반드시 0이어야 함)**:
```sql
SELECT COUNT(*) FROM academy_classes WHERE owner_teacher_id IS NULL;
```

```bash
mysql -u root -p academy < migrations/2026-04-11-03-enforce-not-null.sql
```

**롤백**:
```sql
ALTER TABLE academy_classes MODIFY COLUMN owner_teacher_id BIGINT NULL;
```

---

## 검증 쿼리 사용 시점

`2026-04-11-validation-queries.sql`는 다음 시점에 실행:
- Phase 2 백필 직후
- Phase 4 NOT NULL 적용 직전
- 정기 점검 (월 1회 권장)

각 쿼리가 검사하는 항목:
1. 멤버십이 0개인 학원 (어드민이라도 1명은 있어야 함)
2. 어드민이 0명인 학원
3. owner가 NULL인 반 (Phase 4 전 0이어야 함)
4. owner인데 그 학원의 멤버가 아닌 반 (정합성 위반 — 위험)
5. 중복 멤버십 (UK 제약으로 발생 불가지만 안전 차원)
6. 고아 멤버십 (존재하지 않는 teacher/academy 참조)

모든 쿼리가 0행 반환이 정상.

---

## 운영 시 주의사항

- **어드민이 owner인 반을 다른 선생님에게 위임할 때**: `/admin/class-owners` 페이지 사용. 새 owner는 반드시 같은 학원의 멤버여야 함 (앱 레벨 검증).
- **선생님 멤버십 제거 시**: 그 선생님이 owner였던 반은 자동으로 어드민(요청자)에게 이관됨. 사후에 적절한 다른 선생님에게 재지정 필요.
- **본인 멤버십 제거 / 본인을 마지막 어드민에서 강등**: 앱 레벨에서 차단됨.
- **`spring.jpa.open-in-view=true`** 가 반드시 켜져 있어야 함. 꺼지면 `TenantFilterStartupCheck`가 앱 시작을 거부함.
