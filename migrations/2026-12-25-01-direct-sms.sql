-- 대표 보호자 문자 테이블을 만든 뒤 한 번만 적용합니다.
-- 학생과 연결되지 않은 직접 입력 번호를 허용합니다. 기존 학생 외래 키는 유지합니다.
ALTER TABLE sms_recipients MODIFY COLUMN student_id BIGINT NULL;
