# 카카오 통합 운영 설정과 DDL 적용 준비

운영 서버 설정은 `/home/suhui/kim-math/.env`에 추가한다. 기존 파일을 새 예시로 교체하지
않고 필요한 항목만 병합한다. 보호자 보유 시각 DDL은 구버전과 양립 가능한 스키마
확장이지만, 실행 중 잠금까지 없는 것은 아니다. 숙제 공유 DDL은 쓰기를 중지하고 적용한다.

## main `fc401e3` 통합 후 확인할 사항

현재 통합 범위와 추가 배포 선행 조건은
[최신 통합 기록](kakao-multi-class-integration.md#main-fc401e3-통합)을 따른다.
HWPX 오답노트의 학생 복사본·서버 ZIP 파기는 로컬에서 연동했다.
[HWPX 파기 설계·운영 준비](hwpx-student-erasure.md)를 확인하고,
`migrations/2026-12-20-01-add-print-notebook-file-deletions.sql`을 새 코드 배포 전에 적용한다.
학생 DB 파기와 파일 삭제 대기를 함께 커밋하며, 파일 실패 시 대기를 보존해 재시도한다.
이미 다운로드한 파일·워커 PC·출력물·백업의 별도 정리는 이 기능의 자동 처리 범위가 아니다.
로컬 검증은 운영 파기 실행이나 배포 승인이 아니다. main에서 추가된 네 DDL의
운영 적용 여부도 이번 통합에서는 조회하지 않았다. 기적용 SQL은 재실행하지 않는다.

카카오·보호자 DDL 여섯 개는 2026-11-28 읽기 전용 운영 점검에서 최종 스키마 일치를
확인했다. 이는 당시 확인 결과이며 이후 운영 스키마를 재검증한 기록은 아니다.
아래 11월 27일 절의 스키마 미준비·테스트 수량은 그 시점의 이력이다.

## 2026-11-27 코드 통합 상태

통합 브랜치는 main `a554849`의 학생 단일 UI·사진 Q&A·PDF/OMR·배포 전 백업 보호장치를
함께 반영했다. 최종 백엔드 667개·프런트 362개·배포 보호장치 22개 테스트와 타입검사·빌드가
통과했다. 충돌 해결·독립 리뷰·검증 범위는
[최신 통합 기록](kakao-multi-class-integration.md#2026-11-27-최신-main-통합과-회귀-검증)을 따른다.

이 결과는 로컬 코드 검증이다. 앞선 11월 27일 읽기 전용 운영 점검에서 확인한 카카오·보호자
스키마 미준비, 실제 카카오 인증 미검증, 공개 연락처와 시행일 확정은 여전히 별도다.
당시 의존성 경고 18개(critical 3, high 11, moderate 4)는 최신 보안 점검 결과가 아니며,
배포 전 최신 영향 분석·대응이 필요하다.
카카오 설정을 반영한다는 이유로 DDL 준비 전에 컨테이너를 재생성하거나 main에 푸시하지 않는다.

## 운영 서버 설정 파일

`deploy/kakao-server.env.example`은 운영 서버에 병합할 설정 조각이다. 기존
`MYSQL_*`, 백업 저장소, OpenAI, Firebase 설정은 보존하고, 실제 비밀값은 서버에만 둔다.
예시의 `REPLACE_WITH_*`를 그대로 사용하거나 `.env` 원본을 Git·채팅·문서에 공유하지 않는다.

| 설정 | 값과 확인 사항 |
| --- | --- |
| `KAKAO_CLIENT_ID` | 카카오 앱 REST API 키. 앱 ID나 JavaScript 키가 아님 |
| `KAKAO_CLIENT_SECRET` | 같은 앱 REST API 키의 클라이언트 시크릿 |
| `KAKAO_REDIRECT_URI` | 기본 `https://kim-math.site/api/auth/kakao/callback`, 콘솔 등록 URI와 정확히 일치 |
| `KAKAO_FRONTEND_BASE_URL` | 기본 `https://kim-math.site`, 실제 사용자 접속 주소 |
| `ALLOWED_ORIGINS` | 허용할 실제 프런트 origin. 여러 개면 쉼표로 지정하고 기존에 필요한 origin은 유지 |
| `GUARDIAN_PRIVACY_OPERATOR_TEACHER_IDS` | 전역 관리가 허용된 `teachers.id` 목록. 빈 값은 전원 거절 |
| `PARENT_CONSENT_REQUIRED` | `false`: 학생 로그인 전에 학부모 동의 링크를 요구하지 않음 |
| `STUDENT_RECONSENT_REQUIRED` | `true`: 현재 학생 본인 동의 전에는 일반 학습 API 차단 |
| `STUDENT_CONSENT_VERSION` | `v2`, 명부에서 발급하는 새 부모 동의 링크 버전 |
| `STUDENT_SIGNUP_CONSENT_VERSION` | `student-v2`, 학생 카카오 가입·본인 재동의 버전 |
| `KAKAO_UNLINK_ENABLED` | 초기 `false`. 어드민 키 권한·테스트 확인 후 외부 해제 작업 시 활성화 |
| `KAKAO_ADMIN_KEY` | 연결 해제 API 권한이 있는 서버 전용 어드민 키. 로그인용 시크릿과 별개 |

키는 새로 발급할 필요 없이 이미 처리한 값이 같은 앱의 올바른 값인지 확인한다.
로그인과 OpenID Connect를 활성화하며 필요하지 않은 개인정보 동의항목을 추가하지 않는다.
[카카오 설정 문서](https://developers.kakao.com/docs/ko/kakaologin/prerequisite)를 따른다.

### Docker Compose에서 실제 반영되는 방식

`.env`는 Compose의 값 치환에 사용되고, `docker-compose.prod.yml`의 `backend.environment`에
나열된 항목만 컨테이너로 전달된다. `.env`에 키를 추가하는 것과 실행 중인 서버에 반영하는
것은 다르다. 통합 브랜치의 Compose 파일이 있어야 새 항목들이 전달된다.
셸에 같은 환경변수가 export되어 있으면 `.env`보다 우선할 수 있으므로 함께 확인한다.
[Docker 공식 환경변수 안내](https://docs.docker.com/compose/how-tos/environment-variables/variable-interpolation/)

서버에서 값 자체를 출력하지 않고 구문을 확인하려면 다음 명령을 사용한다.

```sh
cd /home/suhui/kim-math
docker compose --env-file .env -f docker-compose.prod.yml config --quiet
```

`config`를 `--quiet` 없이 실행하면 비밀값이 출력될 수 있다. 설정을 고쳐도 기존
컨테이너는 바뀌지 않으며 단순 `docker compose restart`로 환경변수가 갱신되지는 않는다.
DDL과 배포 승인이 끝난 뒤 올바른 이미지·Compose로 컨테이너를 재생성한다.
[Docker restart 안내](https://docs.docker.com/reference/cli/docker/compose/restart/)

### 서버 환경변수가 아닌 프런트 설정

공개 문의 이메일 `VITE_PRIVACY_CONTACT_EMAIL`은 브라우저 번들에 포함되는 빌드 시점 값이다.
운영 서버의 루트 `.env`에 넣어도 이미 빌드한 정적 화면에는 반영되지 않는다.
현재 저장소의 `frontend/.env.production`에 공개 이메일이 등록돼 있다. `frontend/Dockerfile`이
이를 복사해 production 빌드를 실행하므로 별도 CI 빌드 인자를 추가하지 않아도 포함된다.
이번 로컬 production 번들에서도 이메일 문자열을 확인했다. 실제 운영 이미지의 반영
여부와 개인정보처리방침의 운영 주체·시행일은 공개 전에 확인한다. 어떤 `VITE_*` 값에도
시크릿·어드민 키를 넣지 않는다.

## 카카오 연결 해제의 의미

로그아웃은 현재 서비스 세션을 종료한다. 학생과 보호자의 연결 해제는 특정 학생의
열람 권한만 종료한다. 카카오 연결 해제는 카카오 계정과 이 서비스 앱의 관계를 해제하는
외부 처리다. 카카오 계정이나 카카오톡 자체를 삭제하는 기능이 아니다.
[카카오 연결 해제 API](https://developers.kakao.com/docs/ko/kakaologin/rest-api#unlink)는
앱에 대한 사용자 동의를 철회하고 발급한 토큰을 폐기한다. 서비스 DB 삭제는 별도로 처리한다.

이 구현은 단독 로그인 계정을 파기할 때 같은 DB 트랜잭션에서 `kakao_unlink_jobs`에
최소 식별자를 저장한다. 운영자는 작업 ID를 재확인하고 수동으로 실행하며 성공 후 대기를
지운다. 다른 학생·교직원·보호자 역할 때문에 공통 Account가 유지되면 등록하지 않는다.
단순 로그아웃·반 종강·학생과 보호자의 관계 해제로 카카오 연결을 끊지 않는다.

`KAKAO_UNLINK_ENABLED=false`여도 카카오 로그인은 가능하다. 다만 외부 해제 대기가 남으므로
탈퇴 처리가 카카오 측까지 끝났다고 안내하지 않는다. 해제 대기 중인 동일 카카오 식별자의
새 가입·로그인은 차단되며 담당자가 작업을 처리해야 한다. 사용자 토큰을 저장하지 않는
구조이므로 실제 호출에는 별도 어드민 키를 사용한다.
[어드민 키 API 권한](https://developers.kakao.com/docs/ko/reference/admin-key-api)

## DDL별 구버전 호환성과 적용 시 주의사항

아래 표는 저장소 SQL과 구버전의 명시적 컬럼 쿼리 기준 판단이다. 실제 운영 이미지 버전·
MySQL 버전·스키마·장기 트랜잭션·테이블 규모 확인을 대신하지 않으며 무중단을 보증하지 않는다.

| DDL | 구버전 코드와의 관계 | 실행 중 서버에 대한 판단 |
| --- | --- | --- |
| `2026-08-22-01-add-accounts-kakao.sql` | 새 계정 테이블·교사 nullable account 컬럼·유일키/FK 추가 | 기존 PIN 조회·쓰기의 명시적 컬럼은 유지. ALTER와 FK 검증의 잠금 확인 필요 |
| `2026-08-22-02-add-student-kakao-signup.sql` | 학생·동의에 nullable 컬럼·유일키/FK 추가 | 기존 행을 카카오 계정으로 임의 연결하지 않음. ALTER 잠금 확인 필요 |
| `2026-08-22-03-add-guardian-access.sql` | 새 보호자 관계·동의·초대 테이블 | 기존 기능의 컬럼 변경 없음. 참조 FK 생성 시 부모 테이블 잠금 가능 |
| `2026-10-10-01-add-student-withdrawn-at.sql` | 학생 최종 퇴원일 nullable 컬럼·인덱스 추가 | 기존 행은 NULL, 기존 PIN 기능 유지. 큰 학생 테이블의 ALTER 시간 확인 |
| `2026-10-11-01-add-kakao-unlink-jobs.sql` | 새 독립 대기 테이블 | 기존 학생 테이블 변경 없음. 기존 테이블이 있으면 재실행하지 않음 |
| `2026-10-19-01-add-guardian-account-lifecycle.sql` | 새 보호자 보유 시각 테이블·기존 queue academy_id의 NOT NULL 완화 | 기존 nonnull 학원별 행 유지. MySQL 8.0의 NULL 허용 ALTER는 테이블을 재구성하며 잠금 0이 아님 |
| `2026-10-20-01-share-homeworks-across-lessons.sql` | 기존 유일키 교체·생성 컬럼·관계 테이블·백필을 포함 | 구앱 계속 쓰기와 혼용하지 않음. 백업·쓰기 중지 후 적용하고 새 코드로 전환 |
| `2026-10-20-01-add-feedback-score-history-count.sql` | 기본값 있는 설정 컬럼 추가 | 기존 코드의 INSERT는 기본값 사용. ALTER 잠금은 별도 |
| `2026-10-20-04-add-submission-error-causes.sql` | nullable 원인 컬럼·상태 기본값·CHECK 추가 | 기존 기록은 미입력 상태 유지. ALTER 잠금·CHECK 지원 버전 확인 |

MySQL 8.0에서 NOT NULL을 NULL로 바꾸는 작업은 INPLACE 방식이어도 테이블 재구성이 필요하다.
현재 SQL은 ALGORITHM·LOCK을 지정하지 않는다. 실행 중 트랜잭션이 대상 테이블의
metadata lock을 잡고 있으면 DDL이 대기하고
다른 요청도 지연될 수 있다. [온라인 DDL 지원 범위](https://dev.mysql.com/doc/refman/8.0/en/innodb-online-ddl-operations.html#online-ddl-column-operations),
[메타데이터 잠금](https://dev.mysql.com/doc/refman/8.0/en/metadata-locking.html)

보호자 DDL만 미적용이고 선행 테이블이 정확하다면 저트래픽 시간에 코드보다 먼저 적용할
수 있는 형태다. 하지만 여러 카카오 ALTER를 한꺼번에 적용하거나 운영 규모를 모르면
짧은 점검 시간을 확보하는 편이 안전하다. 숙제 공유는 반드시 쓰기를 중지한다.
이미 숙제 공유를 적용한 운영 DB에는 그 SQL을 다시 실행하지 않는다.

DDL만 적용한 직후와 새 기능을 사용한 뒤의 롤백 조건도 다르다. 새 보호자 연결·보유 행이
생기면 이를 모르는 구버전의 삭제 경로가 FK로 막힐 수 있다. `academy_id IS NULL`인 전역
해제 작업도 구버전의 학원별 화면에서는 처리되지 않는다. 코드만 이전 이미지로 바꾸면
모든 기능이 원복된다고 가정하지 않고, 새 테이블·대기 데이터를 보존하며 별도로 검토한다.

## 실제 운영 적용 순서

1. 운영 중인 이미지 태그/다이제스트, DB 버전, 적용된 DDL을 확인한다. 로컬 main과 실제
   운영 서버가 같은 버전이라고 가정하지 않는다.
2. 별도 DB에서 복원할 수 있는 백업을 확보하고, 미적용 파일과 실행 순서만 확정한다.
3. DDL을 적용할 시간과 쓰기 중지 범위를 정한다. 장기 트랜잭션을 확인하되 임의 종료하지 않는다.
4. 카카오 계정 8/22 세 파일 → 학생 퇴원일 → 해제 대기 → 보호자 보유 시각 순으로
   미적용 SQL만 실행한다. 실제 스키마에 선행 객체가 있으면 중복 실행하지 않는다.
5. 각 파일의 검증 쿼리·FK·유일키·NULL 허용을 확인한다. MySQL DDL은 자동 커밋되므로
   중간 실패가 파일 전체 롤백을 뜻하지 않는다. 실패하면 처음부터 재실행하지 말고
   적용 상태를 먼저 확인한다.
6. 서버 `.env`와 개인정보 고지·시행일·공개 연락처를 준비한다.
7. 최종 검증이 끝난 뒤 main 머지·푸시를 승인한다. 현재 GitHub Actions는 main push로
   자동 배포되며 그 전에 준비를 끝내야 한다.
8. 정상 기동, 기존 PIN, 카카오 연결·초대·탈퇴, 운영자 권한과 외부 해제 대기를 확인한다.

이번 작업에서는 운영 DB 접속·DDL 적용·카카오 실제 호출·푸시·배포를 하지 않는다.
개발용 최소 스키마의 SQL 회귀와 실제 운영 앱을 계속 실행한 무중단 부하 검증은 구분한다.

## 2026-10-31 로컬 검증 기록

통합 브랜치 `codex/kakao-multi-class-integration`에 최신 `origin/main`의 `f87b7b2`를
반영했다. 충돌 없이 병합했으며 병합 커밋은 `f14981d`다. 원래 작업 디렉터리의 브랜치와
미커밋 숙제 SQL은 변경하지 않았다. 원격 푸시·운영 배포는 하지 않았다.

| 검증 | 결과 | 범위의 한계 |
| --- | --- | --- |
| `./gradlew test bootJar --console=plain` | 74 suites, 512 tests 통과, JAR 빌드 성공 | 운영 DB·실제 카카오 인증 아님 |
| 프런트 `npm run test`, `npm run type-check`, `npm run build` | 47 files, 281 tests 통과, 타입검사·빌드 성공 | 실브라우저·실제 카카오 리다이렉트 아님 |
| `docker compose ... config --quiet` | 예시 설정과 가짜 DB 값으로 구문 검증 통과 | 실제 서버 비밀값·접속·권한 검증 아님 |
| MySQL 8.0.44 SQL 호환성 회귀 | 6개 카카오/개인정보 SQL, 5 tests 통과 | 최소 구스키마 fixture이며 운영 앱 기동·운영 규모 부하 검증 아님 |
| 같은 MySQL의 기존 숙제 공유 SQL 회귀 | 13 tests 통과, 백필·제약·롤백 사전 거절 검증 | 운영 적용 완료 여부·실데이터 규모 검증 아님 |

SQL 테스트는 기존 PIN·동의·기록 시각 보존, 명시 컬럼 INSERT·UPDATE·SELECT,
기존 학원별 대기 보존과 전역 대기 허용, FK·유일 제약을 확인했다. 장기 트랜잭션 아래
ALTER의 `1205` 잠금 대기 실패와 앞선 CREATE TABLE만 커밋되는 상황도 재현했다.
트랜잭션 종료 후 미적용 ALTER만 실행하면 성공했다.

`migrations/tests/test_kakao_privacy_compatibility.py`는 전용 이름·라벨·네트워크 격리·
tmpfs 데이터 경로를 확인한 테스트 컨테이너에서만 실행한다. 운영 컨테이너를 지정하지
않는다. 테스트 DB는 매번 생성·삭제하며 테스트 컨테이너는 검증 뒤 별도로 정리한다.

의존성 점검은 별도 미해결 항목이다. 현재 잠금 파일은 `origin/main`과 동일하지만,
`npm audit --omit=dev`에서 15개 패키지 경고(critical 3, high 11, moderate 1)가 보고됐다.
네이티브·Node 도구와 전이 의존성도 포함하므로 웹 배포의 실제 노출 여부는 별도 분석해야
한다. 자동 버전 변경은 하지 않았으며 최종 배포 승인 전에 영향 확인·업데이트·회귀검증이
필요하다. 테스트 통과를 보안 점검 완료로 해석하지 않는다.
