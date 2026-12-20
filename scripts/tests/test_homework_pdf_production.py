import gzip
import importlib.util
from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch

spec = importlib.util.spec_from_file_location('pdf_production', Path(__file__).parents[1] / 'homework-pdf-production.py')
ops = importlib.util.module_from_spec(spec)
spec.loader.exec_module(ops)


class ProductionGuardTests(unittest.TestCase):
    def test_limits_migration_is_pinned_and_rejects_modified_sql(self):
        data = (Path(__file__).parents[2] / ops.LIMITS_MIGRATION).read_bytes()
        with patch.object(ops, 'source_file', return_value=data):
            self.assertIn(b'52428800', ops.limits_source('a' * 40))
        with patch.object(ops, 'source_file', return_value=b'DROP TABLE homeworks;'):
            with self.assertRaisesRegex(RuntimeError, 'checksum mismatch'):
                ops.limits_source('a' * 40)

    def test_partial_limits_stop_before_backup_or_production_sql(self):
        with patch.object(ops, 'verify_runtime'), patch.object(ops, 'verify_limits', side_effect=RuntimeError('partial limits')), \
                patch.object(ops, 'backup_pair') as backup, patch.object(ops, 'sql') as sql:
            with self.assertRaisesRegex(RuntimeError, 'partial limits'):
                ops.expand_limits('a' * 40, 'b' * 40)
            backup.assert_not_called()
            sql.assert_not_called()

    def test_failed_limits_rehearsal_never_executes_production_ddl(self):
        with patch.object(ops, 'verify_runtime'), patch.object(ops, 'verify_limits'), \
                patch.object(ops, 'limits_source', return_value=b'ALTER TABLE homework_pdf_questions DROP CHECK ck_pdf_question_position;'), \
                patch.object(ops, 'sql', return_value='0\t0') as sql, patch.object(ops.shutil, 'disk_usage') as disk, \
                patch.object(ops, 'schema_signature'), patch.object(ops, 'limits_restore_resources'), patch.object(ops, 'cleanup_failed_restore'), \
                patch.object(ops, 'backup_pair', side_effect=lambda expected,restore_verifier:restore_verifier(Path('/backup/db.sql.gz'))), \
                patch.object(ops, 'isolated_limits_restore', side_effect=RuntimeError('rehearsal failed')), patch.object(ops, 'atomic_file') as write:
            disk.return_value.free = 2 * 1024 ** 3
            with self.assertRaisesRegex(RuntimeError, 'rehearsal failed'):
                ops.expand_limits('a' * 40, 'b' * 40)
            self.assertTrue(all(call.args[0].startswith('SELECT ') for call in sql.call_args_list))
            write.assert_not_called()

    def test_limits_sql_is_pinned_and_partial_changes_stop_before_backup(self):
        source = Path(__file__).parents[2] / ops.LIMITS_MIGRATION
        with patch.object(ops, 'source_file', return_value=source.read_bytes()):
            # Source normalization is identical to production downloads.
            data = source.read_bytes().replace(b'\r\n', b'\n')
            self.assertEqual(ops.hashlib.sha256(data).hexdigest(), ops.LIMITS_HASH)
        with patch.object(ops, 'verify_runtime'), patch.object(ops, 'verify_limits', side_effect=RuntimeError('partial migration')), \
                patch.object(ops, 'backup_pair') as backup, patch.object(ops, 'sql') as sql:
            with self.assertRaisesRegex(RuntimeError, 'partial'):
                ops.expand_limits('a' * 40, 'b' * 40)
            backup.assert_not_called()
            sql.assert_not_called()

    def test_limits_verification_checks_actual_enforced_expressions(self):
        rows = ('homework_pdf_imports\tck_pdf_import_pages\t(`page_count` between 1 and 100)\tYES\n'
                'homework_pdf_imports\tck_pdf_import_size\t(`file_size` between 5 and 52428800)\tYES\n'
                'homework_pdf_questions\tck_pdf_question_position\t(`position` between 1 and 300)\tYES')
        with patch.object(ops, 'sql', return_value=rows):
            ops.verify_limits()
            with self.assertRaises(RuntimeError):
                ops.verify_limits(expanded=False)
        with patch.object(ops, 'sql', return_value=rows.replace('YES', 'NO')):
            with self.assertRaisesRegex(RuntimeError, 'not enforced'):
                ops.verify_limits()
    def test_exam_migration_is_pinned_to_the_reviewed_sql(self):
        source = Path(__file__).parents[2] / ops.EXAM_MIGRATION
        with patch.object(ops, 'source_file', return_value=source.read_bytes()):
            self.assertIn(b'CREATE TABLE exam_pdf_imports', ops.exam_migration_source('a' * 40))
        with patch.object(ops, 'source_file', return_value=b'DROP TABLE tests;'):
            with self.assertRaisesRegex(RuntimeError, 'checksum mismatch'):
                ops.exam_migration_source('a' * 40)

    def test_existing_exam_tables_stop_before_backup_or_ddl(self):
        with patch.object(ops, 'verify_runtime'), patch.object(ops, 'exam_feature_tables', return_value=['exam_pdf_imports']), \
                patch.object(ops, 'backup_pair') as backup, patch.object(ops, 'sql') as sql:
            with self.assertRaisesRegex(RuntimeError, 'do not rerun'):
                ops.migrate_exam('a' * 40, 'b' * 40)
            backup.assert_not_called()
            sql.assert_not_called()

    def test_failed_exam_rehearsal_never_executes_production_ddl(self):
        with patch.object(ops, 'verify_runtime'), patch.object(ops, 'exam_feature_tables', return_value=[]), \
                patch.object(ops, 'sql', side_effect=['0\t0', '0', '0', '0', '0', '0', '0']) as sql, \
                patch.object(ops.shutil, 'disk_usage') as disk, patch.object(ops, 'exam_migration_source', return_value=b'CREATE TABLE exam_pdf_imports(id INT);'), \
                patch.object(ops, 'schema_signature'), patch.object(ops, 'backup_pair', return_value={'databaseBackup':'/backup/database.sql.gz','originalsBackup':'/backup/pdf.tar.gz'}), \
                patch.object(ops, 'restore_check', side_effect=RuntimeError('rehearsal failed')), patch.object(ops, 'atomic_file') as write:
            disk.return_value.free = 2 * 1024 ** 3
            with self.assertRaisesRegex(RuntimeError, 'rehearsal failed'):
                ops.migrate_exam('a' * 40, 'b' * 40)
            self.assertTrue(all(call.args[0].startswith('SELECT ') for call in sql.call_args_list))
            write.assert_not_called()

    def test_exam_schema_verification_rejects_partial_tables_and_missing_constraints(self):
        with patch.object(ops, 'sql', return_value='exam_pdf_imports\t23'):
            with self.assertRaisesRegex(RuntimeError, 'columns do not match'):
                ops.verify_exam_feature_schema()
        columns = 'exam_pdf_imports\t23\nexam_pdf_questions\t17'
        constraints = 'CHECK\t4\nFOREIGN KEY\t6\nPRIMARY KEY\t2\nUNIQUE\t4'
        with patch.object(ops, 'sql', side_effect=[columns, '', constraints]):
            ops.verify_exam_feature_schema()
        with patch.object(ops, 'sql', side_effect=[columns, '', 'PRIMARY KEY\t2']):
            with self.assertRaisesRegex(RuntimeError, 'constraints do not match'):
                ops.verify_exam_feature_schema()

    def test_exam_archive_validates_column_and_disallows_partial_schema(self):
        columns = 'exam_pdf_imports\t24\nexam_pdf_questions\t17'
        constraints = 'CHECK\t4\nFOREIGN KEY\t6\nPRIMARY KEY\t2\nUNIQUE\t4'
        with patch.object(ops, 'sql', side_effect=[columns, 'datetime(6)\tYES\t1\t24', constraints]):
            ops.verify_exam_feature_schema()
        for invalid in ['', 'datetime(6)\tNO\t1\t24', 'date\tYES\t1\t24', 'datetime(6)\tYES\t1\t23']:
            with patch.object(ops, 'sql', side_effect=[columns, invalid, constraints]):
                with self.assertRaises(RuntimeError):
                    ops.verify_exam_feature_schema()

    def test_exam_archive_stops_on_wrong_sql_or_failed_restore(self):
        data = (Path(__file__).parents[2] / ops.EXAM_ARCHIVE_MIGRATION).read_bytes()
        self.assertEqual(data.strip(), ops.EXAM_ARCHIVE_SQL)
        with patch.object(ops, 'source_file', return_value=ops.ARCHIVE_SQL), patch.object(ops, 'sql') as write:
            with self.assertRaisesRegex(RuntimeError, 'Unapproved'):
                ops.migrate_archive('a' * 40, 'b' * 40, exam=True)
            write.assert_not_called()
        with patch.object(ops, 'source_file', return_value=data), patch.object(ops, 'sql') as write, \
                patch.object(ops, 'archive_preconditions', return_value='stable'), \
                patch.object(ops, 'limits_restore_resources'), patch.object(ops, 'backup_pair', side_effect=RuntimeError('restore failed')):
            with self.assertRaisesRegex(RuntimeError, 'restore failed'):
                ops.migrate_archive('a' * 40, 'b' * 40, exam=True)
            write.assert_not_called()

    def test_exam_archive_writes_only_exam_sql_once_after_verified_backup(self):
        with patch.object(ops, 'source_file', return_value=ops.EXAM_ARCHIVE_SQL), \
                patch.object(ops, 'archive_preconditions', return_value='stable'), \
                patch.object(ops, 'limits_restore_resources'), patch.object(ops, 'backup_pair'), \
                patch.object(ops, 'sql', side_effect=RuntimeError('write failed')) as write:
            with self.assertRaisesRegex(RuntimeError, 'write failed'):
                ops.migrate_archive('a' * 40, 'b' * 40, exam=True)
            write.assert_called_once_with('SET SESSION lock_wait_timeout=15;\n' + ops.EXAM_ARCHIVE_SQL.decode())

    def test_paired_backup_includes_exam_originals_when_schema_exists(self):
        homework = 'a' * 36 + '\t' + 'b' * 64
        exam = 'c' * 36 + '\t' + 'd' * 64
        with patch.object(ops, 'sql', side_effect=['1', homework + '\n' + exam]) as sql:
            self.assertEqual(len(ops.registered_originals()), 2)
            self.assertIn('UNION ALL SELECT storage_key,file_sha256 FROM exam_pdf_imports', sql.call_args.args[0])
        with patch.object(ops, 'sql', side_effect=['0', homework]) as sql:
            self.assertEqual(len(ops.registered_originals()), 1)
            self.assertNotIn('exam_pdf_imports', sql.call_args.args[0])

    def test_duplicate_original_keys_are_rejected_before_archiving(self):
        row = 'a' * 36 + '\t' + 'b' * 64
        with patch.object(ops, 'sql', side_effect=['1', row + '\n' + row]):
            with self.assertRaisesRegex(RuntimeError, 'Invalid registered original metadata'):
                ops.registered_originals()

    def test_wrong_database_fingerprint_stops_operation(self):
        with patch.object(ops, 'sql', return_value='kim_math\t8.0.46\twrong-server'):
            with self.assertRaisesRegex(RuntimeError, 'target does not match'):
                ops.database_guard()

    def test_migration_content_is_pinned(self):
        with patch.object(ops, 'source_file', return_value=b'DROP DATABASE kim_math;'):
            with self.assertRaisesRegex(RuntimeError, 'checksum mismatch'):
                ops.migration_source('a' * 40)

    def test_scratch_names_never_accept_an_application_database_name(self):
        for identifier in ('kim_math', '../kim_math', 'a' * 23, 'z' * 24):
            with self.assertRaises(RuntimeError):
                ops.scratch_names(identifier)
        database, user = ops.scratch_names('a' * 24)
        self.assertNotEqual(database, ops.DATABASE)
        self.assertLessEqual(len(user), 32)

    def test_restore_rejects_database_switches_and_incomplete_backups(self):
        with tempfile.TemporaryDirectory() as temporary:
            path = Path(temporary) / 'database.sql.gz'
            for data in (b'USE kim_math;\n-- Dump completed on today\n', b'CREATE TABLE t(id INT);\n'):
                with gzip.open(path, 'wb') as file:
                    file.write(data)
                with self.assertRaises(RuntimeError):
                    ops.validate_dump(path)
            with gzip.open(path, 'wb') as file:
                file.write(b'CREATE TABLE t(id INT);\n-- Dump completed on today\n')
            ops.validate_dump(path)

    def test_setting_update_preserves_unrelated_secrets_and_removes_duplicate_flags(self):
        with tempfile.TemporaryDirectory() as temporary, patch.object(ops, 'ROOT', Path(temporary)):
            path = Path(temporary) / '.env'
            path.write_text('OPENAI_API_KEY=unit-test-only\nHOMEWORK_PDF_ENABLED=false\nexport HOMEWORK_PDF_ENABLED=true\nOTHER=keep\n')
            ops.update_settings({'HOMEWORK_PDF_ENABLED': 'false'})
            result = path.read_text()
            self.assertEqual(result.count('HOMEWORK_PDF_ENABLED='), 1)
            self.assertIn('OPENAI_API_KEY=unit-test-only\n', result)
            self.assertIn('OTHER=keep\n', result)
            with self.assertRaises(RuntimeError):
                ops.update_settings({'HOMEWORK_PDF_ENABLED': 'true\nOTHER=changed'})

    def test_existing_feature_tables_stop_before_backup_or_any_ddl(self):
        with patch.object(ops, 'verify_target'), patch.object(ops, 'database_guard'), \
                patch.object(ops, 'feature_tables', return_value=['homework_pdf_imports']), \
                patch.object(ops, 'backup_directory') as backup, patch.object(ops, 'sql') as sql:
            with self.assertRaisesRegex(RuntimeError, 'do not rerun'):
                ops.migrate('a' * 40, 'b' * 40)
            backup.assert_not_called()
            sql.assert_not_called()

    def test_archive_schema_accepts_only_the_reviewed_nullable_column(self):
        constraints = 'CHECK\t3\nFOREIGN KEY\t6\nPRIMARY KEY\t2\nUNIQUE\t4'
        for size, column in [(22, ''), (23, 'datetime(6)\tYES\t1\t23')]:
            rows = f'homework_pdf_imports\t{size}\nhomework_pdf_questions\t13'
            with patch.object(ops, 'sql', side_effect=[rows, column, constraints]):
                ops.verify_feature_schema()
        for invalid in ['', 'datetime(6)\tNO\t1\t23', 'datetime(6)\tYES\t0\t23', 'date\tYES\t1\t23']:
            with patch.object(ops, 'sql', side_effect=[rows, invalid, constraints]):
                with self.assertRaises(RuntimeError):
                    ops.verify_feature_schema()

    def test_archive_rejects_changed_sql_and_stops_before_write_if_backup_or_snapshot_fails(self):
        data = (Path(__file__).parents[2] / ops.ARCHIVE_MIGRATION).read_bytes()
        self.assertEqual(data.strip(), ops.ARCHIVE_SQL)
        with patch.object(ops, 'source_file', return_value=data + b' OTHER'), patch.object(ops, 'sql') as write:
            with self.assertRaisesRegex(RuntimeError, 'Unapproved'):
                ops.migrate_archive('a' * 40, 'b' * 40)
            write.assert_not_called()
        for failure in [RuntimeError('backup failed'), None]:
            with patch.object(ops, 'source_file', return_value=data), patch.object(ops, 'sql') as write, \
                    patch.object(ops, 'archive_preconditions', side_effect=['before', 'changed']), \
                    patch.object(ops, 'limits_restore_resources'), patch.object(ops, 'backup_pair', side_effect=failure):
                with self.assertRaisesRegex(RuntimeError, 'backup failed|changed during backup'):
                    ops.migrate_archive('a' * 40, 'b' * 40)
                write.assert_not_called()

    def test_archive_write_failure_is_not_retried(self):
        with patch.object(ops, 'source_file', return_value=ops.ARCHIVE_SQL), \
                patch.object(ops, 'archive_preconditions', return_value='stable'), \
                patch.object(ops, 'limits_restore_resources'), patch.object(ops, 'backup_pair'), \
                patch.object(ops, 'sql', side_effect=RuntimeError('write failed')) as write:
            with self.assertRaisesRegex(RuntimeError, 'write failed'):
                ops.migrate_archive('a' * 40, 'b' * 40)
            write.assert_called_once_with('SET SESSION lock_wait_timeout=15;\n' + ops.ARCHIVE_SQL.decode())

    def test_partial_schema_is_rejected(self):
        with patch.object(ops, 'sql', return_value='homework_pdf_imports\t22'):
            with self.assertRaisesRegex(RuntimeError, 'columns do not match'):
                ops.verify_feature_schema()

    def test_old_frontend_revision_is_not_reported_as_a_completed_deployment(self):
        expected = 'a' * 40
        with patch.object(ops, 'verify_target', return_value={}), patch.object(ops, 'database_guard'), \
                patch.object(ops, 'verify_feature_schema'), patch.object(ops, 'inspect', side_effect=[expected, 'old-frontend']):
            with self.assertRaisesRegex(RuntimeError, 'kim-math-frontend image'):
                ops.verify_runtime(expected)

    def test_failed_restore_cleans_only_its_own_schema_and_user(self):
        with tempfile.TemporaryDirectory() as temporary:
            path = Path(temporary) / 'database.sql.gz'
            with gzip.open(path, 'wb') as file:
                file.write(b'-- Dump completed on today\n')
            with patch.object(ops.secrets, 'token_hex', side_effect=['a' * 24, 'b' * 48]), \
                    patch.object(ops, 'sql', side_effect=['1', '0', '0', '', '']) as sql, \
                    patch.object(ops.subprocess, 'Popen', side_effect=RuntimeError('restore unavailable')):
                with self.assertRaisesRegex(RuntimeError, 'restore unavailable'):
                    ops.restore_check(path, b'CREATE TABLE homework_pdf_imports(id INT);')
                cleanup = sql.call_args.args[0]
                self.assertIn('DROP DATABASE IF EXISTS `km_pdf_verify_' + 'a' * 24 + '`', cleanup)
                self.assertNotIn('`kim_math`', cleanup)
                self.assertIn("DROP USER IF EXISTS 'pdfv_" + 'a' * 24 + "'@'localhost'", cleanup)


if __name__ == '__main__':
    unittest.main()
