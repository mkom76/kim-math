-- Approved scope: widen only homework PDF limits; no row rewrites or deletes.
-- MySQL 8.0.16+. Verify the old checks and back up DB + PDFs first.
-- Run once, before deploying the new code. Stop on error; never use --force.
-- Each ALTER is atomic; the two statements are not one transaction.
ALTER TABLE homework_pdf_imports
    DROP CHECK ck_pdf_import_size,
    DROP CHECK ck_pdf_import_pages,
    ADD CONSTRAINT ck_pdf_import_size CHECK (file_size BETWEEN 5 AND 52428800),
    ADD CONSTRAINT ck_pdf_import_pages CHECK (page_count BETWEEN 1 AND 100);

ALTER TABLE homework_pdf_questions
    DROP CHECK ck_pdf_question_position,
    ADD CONSTRAINT ck_pdf_question_position CHECK (position BETWEEN 1 AND 300);
