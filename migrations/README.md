# Migrations Runbook

이 디렉토리의 SQL은 운영자가 직접 실행하는 일회성 마이그레이션입니다. 자동 마이그레이션 도구(예: Flyway, Liquibase)는 사용하지 않습니다.

## 2026-10-20: 시험별 오답 원인 기록

오답 원인 기능 코드 배포 전에 `2026-10-20-04-add-submission-error-causes.sql`을 적용합니다.
`student_submissions`에 원인별 nullable 정수 5개와 재확인 상태를 추가합니다.
기존 제출의 원인 값은 `NULL`(미입력)을 유지하며, 기록된 0과 구분합니다.

```sql
SHOW COLUMNS FROM student_submissions LIKE 'error_cause%';
SHOW CREATE TABLE student_submissions;
```

음수 건수는 CHECK 제약으로 거부합니다. 답안 수정·재채점 후에는 원인을 보존하고
재확인 상태만 바꿉니다. 롤백은 기존 코드로 복귀한 뒤
`2026-10-20-04-add-submission-error-causes_rollback.sql`로 수행하며, 원인 기록이 삭제됩니다.
실제 운영 DB에는 이 작업에서 적용하지 않습니다.

## 2026-10-20: 하나의 숙제를 여러 수업에 배정

적용 파일은 **`2026-10-20-01-share-homeworks-across-lessons.sql` 한 개**입니다. 이전의 01 → 02 → 03 초안을 최종 구조로 합쳤습니다. 숙제 내용은 공유하고, 진도·채점·질문·재제출 표시는 수업별로 관리합니다.

| 대상 | 변경 |
| --- | --- |
| `lesson_homeworks` | 숙제와 여러 수업의 연결 |
| `student_lessons` | 해당 수업의 학생별 숙제 배정 |
| `student_homeworks` | 원본 수업 및 학생·숙제·수업별 유일 제약 |
| `student_homework_classes` | 배정 해제 후에도 유지할 반별 기록 접근 범위 |
| `clinic_homework_progress` | 학생 숙제 기록별 스냅샷 연결·유일 제약, 기존 학생·숙제 단위 유일 키 교체 |

MySQL 8.0.16 이상에서 기존 숙제 공유 초안이 **미적용인 DB**에 한 번만 실행합니다. 백엔드 배포 전에 DB를 백업하고 애플리케이션의 쓰기를 중지합니다. `mysql --force`는 사용하지 않습니다.

```bash
mysql -u <user> -p <database> < migrations/2026-10-20-01-share-homeworks-across-lessons.sql
```

SQL 끝의 검증 결과 `issue_count` 네 개가 모두 `0`인지 확인한 뒤 새 백엔드를 시작합니다. 기존 숙제·학생 숙제 행을 복제하거나 삭제하지 않으며 채점·질문·재제출 표시, 피드백·출결·작성자·AI 여부와 기존 생성·수정 시각을 유지합니다. 수업 없는 기존 학생 숙제는 `lesson_id = NULL`로 남기며 생성 컬럼 `lesson_scope_id = 0`으로 중복을 막습니다. 다른 반의 클리닉 스냅샷이나 대응 학생 숙제가 없는 스냅샷은 기존 값을 유지하고 새 기록에 연결하지 않습니다.

다음 경우에는 영구 테이블 변경 전에 중단합니다.

- 기존 초안의 테이블·컬럼·학생/숙제 유일 키가 있거나 이미 최종 SQL을 적용한 경우
- 같은 학생·숙제 기록이 중복인 경우
- 같은 학생·수업에 숙제가 두 개 이상인 경우
- 같은 클리닉·학생·숙제 스냅샷이 중복인 경우

제약 이름 `ck_homework_migration_*`이 중단 원인을 가리킵니다. 중복 데이터는 다음 쿼리로 확인합니다. 실제 기록을 확인해 정리한 뒤 실행하며, 임의로 병합하거나 채점을 여러 수업에 복사하지 않습니다.

```sql
SELECT student_id, homework_id, COUNT(*) AS record_count
FROM student_homeworks GROUP BY student_id, homework_id HAVING COUNT(*) > 1;

SELECT sh.student_id, h.lesson_id, COUNT(*) AS assignment_count
FROM student_homeworks sh JOIN homeworks h ON h.id = sh.homework_id
WHERE h.lesson_id IS NOT NULL
GROUP BY sh.student_id, h.lesson_id HAVING COUNT(*) > 1;

SELECT clinic_id, student_id, homework_id, COUNT(*) AS snapshot_count
FROM clinic_homework_progress GROUP BY clinic_id, student_id, homework_id HAVING COUNT(*) > 1;
```

이전 01/02/03 초안을 이미 적용한 DB는 통합 파일을 실행하지 않고 실제 스키마와 적용 이력을 먼저 대조합니다. MySQL DDL은 자동 커밋되므로 중간 실패 시 SQL 전체가 롤백되지 않습니다. 데이터 이관은 DDL 뒤 별도 트랜잭션으로 처리합니다. 오류가 나면 서비스를 계속 중지한 상태에서 백업 복구 또는 적용된 DDL 확인 후 복구하며 파일을 처음부터 다시 실행하지 않습니다.

IDE에서 문장별로 실행할 때는 같은 DB 연결을 유지합니다. 데이터 이관의 UPDATE에는 아직 이관되지 않은 행만 선택하는 WHERE가 있습니다. IDE의 안전 검사에서 UPDATE가 차단된 경우 연결·트랜잭션이 유지되어 있다면 수정한 해당 문장부터 이어서 실행합니다. 이미 실행한 DDL부터 다시 시작하지 않습니다. 연결이 끊겼거나 ROLLBACK했다면 데이터 이관 상태를 먼저 확인합니다.

롤백은 **`2026-10-20-01-share-homeworks-across-lessons_rollback.sql` 한 개**입니다. 서비스 중지 후 사용하며, 신규 공유 연결·원본 수업·명시적 배정 해제·반 이력 또는 기존 클리닉 유일 제약과 충돌하는 스냅샷이 있으면 테이블 변경 전에 중단합니다. 기존 구조로 표현할 수 있는 상태에서만 스키마를 되돌립니다. 이관 중 새로 생긴 빈 `student_lessons` 행과 이후 수정된 채점·피드백까지 되돌리는 데이터 복구는 아니며, 배포 전 상태의 완전한 복구에는 백업이 필요합니다.

```bash
mysql -u <user> -p <database> < migrations/2026-10-20-01-share-homeworks-across-lessons_rollback.sql
```

개발용 MySQL의 회귀 검증은 `python3 migrations/tests/test_homework_sharing.py --container <test-mysql-container>`로 실행합니다. 이 명령은 해당 컨테이너의 root 무암호 접속을 사용해 임시 DB만 생성·제거하므로 테스트 전용 컨테이너에서 실행합니다. 실제 운영 데이터 분포와 DDL 소요 시간·잠금 영향은 별도 확인이 필요합니다.

## 2026-10-20: AI 피드백 이전 시험 반영 개수

코드 배포 전에 `2026-10-20-01-add-feedback-score-history-count.sql`을 적용합니다.
`feedback_prompt_templates.score_history_count`는 선생님별 성적 이력 반영 개수이며,
기존 설정은 기본값 3으로 채워집니다. 0은 추이 반영 끄기, 1~10은 이번 시험을 제외한
이전 시험 최대 반영 개수입니다. 커스텀 프롬프트 활성화 여부와 관계없이 적용됩니다.

적용 후 컬럼의 기본값이 3이고 검증 쿼리의 `invalid_score_history_count`가 0인지 확인합니다.
롤백 파일은 이전 코드로 복귀한 후 실행하며 저장된 반영 개수 설정을 삭제합니다.

## 2026-10-19: 보호자 역할별 보유 시각과 운영자 파기

**푸시·배포 전** `2026-10-19-01-add-guardian-account-lifecycle.sql`을 적용합니다.
기존 Account·보호자 DDL 및 `2026-10-11-01-add-kakao-unlink-jobs.sql`이 선행되어야 합니다.
새 `guardian_account_lifecycles` 테이블은 보호자 실제 이용/마지막 연결 해제 시각을
공통 Account와 분리하고, 행 ID로 보호자 역할의 재가입 세대를 구분합니다.
`kakao_unlink_jobs.academy_id`는 서비스 운영자 전용 작업을 위해 NULL을 허용합니다.
기존 학원별 작업의 학원 ID를 바꾸거나 채워 넣지 않습니다.

운영자는 보호자 계정이 아직 없다고 확인했습니다. 기존 GUARDIAN 역할이 발견되면
먼저 조사하며 다른 역할의 로그인 시각으로 백필하지 않습니다. 실제 보호자 가입·로그인에서
시각을 기록하고, 알 수 없는 과거 시각은 추정해 만료 처리하지 않습니다. 기존 보호자
세션에 새 세대 ID가 없으면 재로그인이 필요합니다.

`GUARDIAN_PRIVACY_OPERATOR_TEACHER_IDS`에 전역 관리가 허용된 **teachers.id**를 쉼표로
지정합니다. Account ID가 아니며, 빈 값은 전원 거절입니다. 학원 관리자로 지정된 것만으로는
권한이 생기지 않습니다. 모든 학원의 보호자 만료 조회·파기 및 학원 없는 해제 대기를
다룰 수 있으므로 최소한의 운영자만 지정하고 서버를 재시작합니다.

파일 마지막의 `SHOW CREATE TABLE`, NULL 허용 여부, 기존 GUARDIAN 역할 점검을 확인합니다.
적용된 일회성 SQL을 다시 실행하지 않습니다. 롤백 파일은 점검 쿼리만 제공합니다.
시각이나 외부 해제 대상을 잃는 DROP/대기 삭제를 롤백 방법으로 사용하지 않습니다.
실제 개인정보 파기는 복구 가능한 DDL 변경이 아니므로 개발용 데이터로 먼저 확인합니다.
이번 작업에서는 운영 DDL·실 카카오 호출·푸시·배포를 실행하지 않았습니다.

## 2026-10-11: 카카오 연결 해제 대기

푸시·배포 전에 `2026-10-11-01-add-kakao-unlink-jobs.sql`을 운영자가 적용합니다.
단독 학생 로그인 계정의 서비스 DB 파기와 같은 트랜잭션에서 최소 카카오 식별자를
대기 테이블에 저장합니다. 학생/계정 FK가 없는 것은 삭제 이후에도 외부 해제 요청을
마칠 수 있게 하기 위한 의도입니다. 식별자는 외부 처리가 완료되면 대기 행과 함께 삭제합니다.

```sql
SHOW CREATE TABLE kakao_unlink_jobs;
SHOW INDEX FROM kakao_unlink_jobs;
SELECT COUNT(*) AS pending_unlink_count FROM kakao_unlink_jobs;
```

재동의 API는 기존 `student_consents`를 재사용하므로 별도 DDL이 없습니다. 기존 카카오
컬럼·테이블 및 아래 최종 퇴원일 DDL은 여전히 필요하며 적용된 파일을 다시 실행하지 않습니다.
실제 카카오 API는 기본값이 꺼져 있고 서버 어드민 키 설정 후 관리자가 건별 재시도합니다.
대기 작업이 남았는데 테이블을 삭제하면 외부 해제 대상 식별자를 잃습니다. 롤백 파일은
따라서 점검 쿼리만 제공하며, 코드 복귀·대기 0건·보존 불필요 확인 후에만 별도로 제거합니다.
이번 개발에서는 운영 DDL이나 카카오 API를 실행하지 않았습니다.

## 2026-10-10: 학생 최종 퇴원일과 3년 보유 기준

개별 반의 종강과 구분되는 `students.withdrawn_at DATETIME(6) NULL` 및 학원별 만료
대상 조회용 `idx_students_academy_withdrawn` 인덱스를 추가합니다. **푸시·배포 전에**
운영자가 `2026-10-10-01-add-student-withdrawn-at.sql`을 적용하고 확인해야 합니다.
이번 로컬 작업에서는 SQL을 실행하지 않습니다. 카카오·다중 반·학생 통합 DDL도
아직 미적용이라면 먼저 기존 적용 순서를 확인합니다.

```sql
ALTER TABLE students
    ADD COLUMN withdrawn_at DATETIME(6) NULL,
    ADD INDEX idx_students_academy_withdrawn (academy_id, withdrawn_at, id);

SHOW COLUMNS FROM students LIKE 'withdrawn_at';
SHOW INDEX FROM students WHERE Key_name = 'idx_students_academy_withdrawn';
```

기존 학생의 퇴원일은 `NULL`로 유지합니다. 마지막 로그인·프로필 수정·반 종강일로
추정 백필하지 않습니다. 운영자는 종료된 소속을 확인한 뒤 학생별 최종 퇴원을 확정합니다.
기간 만료 자동 삭제 스케줄은 없고, 관리자 미리보기·학생 ID 확인을 거쳐 개별 실행합니다.

운영 파기를 사용하기 전 실제 학생 ID 참조 테이블 목록을
`StudentPrivacyPurgeService`의 고정 목록과 대조합니다. FK의 `DELETE_RULE`과 FK 없는
학생 ID 컬럼도 확인해야 합니다. 알 수 없는 RESTRICT/NO ACTION FK는 삭제 실패 시
전체 롤백을 유도하지만, CASCADE나 FK 없는 테이블의 누락까지 탐지해주지는 않습니다.

롤백 파일은 이전 코드로 복귀한 후, 기록된 퇴원일을 보존할 필요가 없음을 확인한 경우에만
사용합니다. 실제 파기한 개인정보는 DDL 롤백으로 복구되지 않습니다. 운영 실행 전 백업
보관·복구 시 재파기 절차까지 정해야 하며, 본 코드 테스트에서 운영 개인정보는 삭제하지 않습니다.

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
