# 학생 파기와 HWPX 오답노트 정리

## 저장 위치

- DB `print_notebook_jobs.payload`는 제작 당시 학생 ID·이름·채점 결과의 복사본이다.
- Windows 워커가 임시 디렉터리에서 학생별 HWPX를 생성하고 ZIP을 서버로 업로드한다.
- 서버 ZIP은 `PRINT_NOTEBOOK_STORAGE_DIR`에 저장한다. 운영 Compose의 기본 경로는
  `/var/lib/kim-math/print-notebooks`이며 비공개 Docker 볼륨 `print-notebooks`를 연결한다.
- 워커 PC·교사 PC에 이미 저장한 파일, 출력물, 운영 백업은 서버 API로 원격 파기하지 않는다.

## 설계 결정

학생 파기는 DB의 제작 복사본과 연결된 서버 ZIP을 함께 대상으로 삼는다. 다른 학생이
함께 담긴 작업도 작업·ZIP 전체를 폐기하지만, 다른 학생의 원래 성적·학습 기록과
무관한 제작 작업은 보존한다. 관리자는 공유 작업과 다른 학생의 제작 복사본 수를 보고
별도로 확인해야 한다. 나머지 학생의 오답노트는 새 작업으로 다시 만들 수 있다.

DB 트랜잭션 안에서 파일을 직접 삭제하는 안은 채택하지 않는다. DB 롤백으로 파일을
복구할 수 없고, 커밋 후 파일 삭제 실패를 숨기면 파기 완료를 잘못 안내하기 때문이다.
대신 학생 DB 파기와 같은 트랜잭션에서 파일 삭제 대기를 기록하고 제작 작업을 지운다.
커밋 후 파일 삭제를 시도하며, 실패·재시작 후에도 대기를 유지해 다시 처리한다.
파일이 남으면 DB 파기와 파일 정리 완료를 구분해 안내한다.

### API 자료형

`StudentPrivacyPurgePreviewDto.printNotebooks`:

```text
revision: string
jobs: number
studentCopies: number
files: number
sharedJobs: number
otherStudentCopies: number
```

복사본 수는 작업별 합계라 같은 학생이 여러 작업에 있으면 중복 집계한다. `files`는
등록된 서버 ZIP 수다. 파일이 이미 없으면 삭제 재시도는 성공으로 수렴한다.

파기 요청은 기존 필드에 `printNotebookRevision`, `printNotebookAcknowledged`를 추가한다.
관련 작업이 있으면 최신 미리보기 revision과 별도 확인을 요구한다. 대상을 읽을 수
없거나 영향이 바뀌었으면 파기를 진행하지 않는다.

파기 결과는 `printNotebooks`, `printNotebookDeletionBatchId`, `printNotebookCleanup`을 포함한다.
정리 결과는 `COMPLETED`(대기 0), `PENDING`(남은 파일 수), `UNKNOWN`(확인 실패, 수량 null)을
구분한다. `UNKNOWN`을 완료로 표시하지 않는다.

관리자 대기 조회는 `GET /api/admin/student-privacy/print-notebook-files`, 재시도는
`POST /api/admin/student-privacy/print-notebook-files/{id}/retry`다. 재시도 본문은
`confirmationJobId`로 작업 ID를 재확인한다. 응답에는 파일 경로나 학생 이름을 노출하지 않는다.

### 상태 소유와 불변 조건

1. `PrintNotebookPrivacyService`는 DB 복사본·미리보기 revision·관련 작업 제거를 담당한다.
2. `PrintNotebookFileDeletionService`는 삭제 대기와 파일 정리 결과를 담당한다. 대기는
   학원 ID·무작위 batch ID·artifact key·처리 시각·실패 코드만 보관하고 학생 정보를 복사하지 않는다.
3. 제작은 기존 채점 기능과 같은 시험 → 선택 학생(ID 정렬) 순서로 잠그고 작업을 만든다.
   파기는 학생 → 계정 → 관련 작업을 잠그며 시험 잠금은 취하지 않는다. 같은 학생 행으로
   직렬화하므로 파기 뒤 늦은 제작이 학생 복사본을 다시 만들 수 없다.
4. 파기는 대상 작업 행을 잠그고 제거한다. 기존 lease의 업로드·이미지·heartbeat·다운로드는
   이후 거절한다. 이미 워커에 전달된 메모리·PC 파일은 원격 삭제했다고 주장하지 않는다.
5. DB 파기가 롤백되면 작업·삭제 대기도 롤백되고 서버 ZIP에는 손대지 않는다.
6. 파일 삭제 대기 처리는 별도 DB 트랜잭션에서 진행한다. 파일이 먼저 없어지고 대기 삭제가
   롤백돼도 다음 재시도가 안전하다. 파일 삭제 실패는 대기와 안전한 실패 코드로 남긴다.
7. 파일 정리는 제작 기능을 꺼도 계속할 수 있어야 한다. 다른 학원의 대기는 조회·수동 실행할 수 없다.
8. 자동 만료 후보도 엔티티가 아닌 ID로 먼저 조회한다. 업로드 잠금을 기다린 뒤 최신 ZIP
   식별자를 읽어, 오래된 캐시 때문에 ZIP을 추적하지 못하는 경우를 막는다.

### 허용한 설계 차이

초안의 제작 학생 → 시험 잠금 순서는 기존 OMR의 시험 잠금 → 학생 FK 잠금과 역전될 수
있어, 구현 검토에서 기존 시험 우선 순서를 유지하도록 조정했다. 학생 잠금은 제작 복사본을
쓰기 전에 반드시 유지하므로 파기 차단 조건은 같다. 요청된 파기 범위·권한은 변경하지 않았다.

## 운영 준비

파일 삭제 대기용 DDL을 코드 배포 전에 적용한다. 이 작업에서는 운영 DDL·푸시·배포를
실행하지 않는다. 대기가 남은 테이블이나 볼륨을 코드 롤백을 이유로 삭제하지 않는다.

1. `migrations/2026-12-20-01-add-print-notebook-file-deletions.sql`은 새 테이블 하나만
   만든다. 기존 학생·제작 테이블을 ALTER하거나 데이터·파일을 지우지 않아 구버전 앱이
   동작하는 동안 미리 적용할 수 있다. 일반적인 DB 권한·자원·메타데이터 잠금 점검은 필요하다.
   새 코드는 `ddl-auto=validate`를 사용하므로 이 DDL 없이 먼저 배포하면 안 된다.
2. 기존 `PRINT_NOTEBOOK_STORAGE_DIR`와 비공개 `print-notebooks` 볼륨 연결을 유지한다.
   새 필수 비밀값이나 환경변수는 없다. `app.print-notebook.file-deletion-retry-ms`의
   기본값은 60초다. 제작 기능을 꺼도 이미 승인된 파일 정리 대기는 재시도한다.
3. 구버전 서버는 학생 잠금 없이 제작할 수 있으므로 신·구 서버를 섞은 상태에서 파기하지
   않는다. 모든 요청 처리 서버가 새 버전으로 전환된 후 관리자 기능을 사용한다.
4. 별도 테스트 학생으로 단독·공유 작업의 영향과 확인 절차, 다운로드 차단을 확인한다.
   `PENDING`·`UNKNOWN`이면 파기가 전혀 안 된 것으로 판단하거나 같은 학생을 다시
   지우려 하지 말고 `학생 관리 → 파기·파일 정리 → 서버 ZIP 정리 대기`를 확인한다.
   저장소 장애를 해결하면 자동 또는 작업 ID 확인 후 수동으로 재시도한다.
5. 대기 실패 코드는 `FILE_DELETE_FAILED`(파일/경로·권한·마운트 점검),
   `STORAGE_NOT_CONFIGURED`(경로 설정 없음), `LIVE_REFERENCE`(다른 제작 작업이 참조)를
   뜻한다. 경로를 바꿔 빈 디렉터리를 제공하는 방식으로 완료 처리하지 않는다.
6. PC 다운로드·워커 비정상 종료 잔여물·출력물·백업의 별도 파기 절차를 유지한다.
   DB/파일 백업을 복원할 때는 이미 승인한 파기도 다시 적용해야 한다.

## 회귀 검증 위치

- `StudentPrintNotebookPrivacyIntegrationTest`: 실제 DB 커밋 후 파일 정리 경계,
  현재·통합 이전 ID/공유 작업·학원 격리, 별도 확인·미리보기 변경, FK 롤백,
  파일 실패·재시도·확인 불가, 잘못된 복사본·공유 파일 참조 차단,
  구 워커 요청과 파기/제작·업로드/만료 경합을 검증한다.
- `PrintFilesDeletionTest`: 실제 임시 파일 삭제·반복 실행, 저장 위치 미연결,
  잘못된 식별자·심볼릭 링크의 거절을 검증한다.
- `StudentPrivacyDialog.test.ts`, `studentPrivacy.test.ts`: 공유 ZIP 경고·별도 확인,
  누락/잘못된 응답에서 파기 차단, DB 완료/파일 대기/확인 불가 구분,
  학생 없이 정리 목록·작업 ID 확인·재시도와 늦은 응답 무시를 검증한다.

백엔드 통합 테스트는 H2 테스트 DB와 합성 ZIP을 사용한다. 운영 MySQL 경쟁,
Windows 한글 앱의 실제 제작·출력, 실제 개인정보·외부 다운로드·백업 파기는
이 테스트 결과만으로 검증된 것으로 보지 않는다.
