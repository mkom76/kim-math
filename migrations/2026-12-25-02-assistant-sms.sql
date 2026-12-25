-- MySQL 8. 문자 테이블이 있는 DB에 배포 전 한 번 적용합니다.
-- 기존 발송은 NULL을 유지합니다. 반이 삭제되어도 발송 내역은 보존합니다.
ALTER TABLE sms_batches ADD COLUMN assistant_class_id BIGINT NULL;
