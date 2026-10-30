"""Check additive Kakao/privacy DDL with synthetic legacy rows in an isolated MySQL container.

This is SQL compatibility coverage, not an old application boot test or a zero-downtime guarantee.
Every database is created by this test and removed afterwards. No production credentials are used.
"""
import argparse
import json
import subprocess
import unittest
import uuid
from pathlib import Path


TEST_CONTAINER = 'kim-math-kakao-ddl-verify-20261031'
MIGRATIONS = Path(__file__).resolve().parents[1]
FILES = (
    '2026-08-22-01-add-accounts-kakao.sql',
    '2026-08-22-02-add-student-kakao-signup.sql',
    '2026-08-22-03-add-guardian-access.sql',
    '2026-10-10-01-add-student-withdrawn-at.sql',
    '2026-10-11-01-add-kakao-unlink-jobs.sql',
    '2026-10-19-01-add-guardian-account-lifecycle.sql',
)
FORWARD = tuple((MIGRATIONS / filename).read_text(encoding='utf-8') for filename in FILES)
BASE_SCHEMA = '''
CREATE TABLE teachers (
    id BIGINT AUTO_INCREMENT PRIMARY KEY, username VARCHAR(64) NOT NULL UNIQUE,
    name VARCHAR(255) NOT NULL, pin VARCHAR(255) NOT NULL,
    created_at DATETIME(6) NOT NULL, updated_at DATETIME(6) NOT NULL);
CREATE TABLE students (
    id BIGINT AUTO_INCREMENT PRIMARY KEY, academy_id BIGINT NOT NULL,
    name VARCHAR(255) NOT NULL, school VARCHAR(255), grade VARCHAR(20),
    pin VARCHAR(255) NOT NULL, parent_phone VARCHAR(30), status VARCHAR(20) NOT NULL,
    created_at DATETIME(6) NOT NULL, updated_at DATETIME(6) NOT NULL);
CREATE TABLE student_consents (
    id BIGINT AUTO_INCREMENT PRIMARY KEY, student_id BIGINT NOT NULL,
    signer_type VARCHAR(20), consent_version VARCHAR(30), consented_at DATETIME(6), token VARCHAR(64),
    FOREIGN KEY (student_id) REFERENCES students(id));
INSERT INTO teachers (id,username,name,pin,created_at,updated_at)
    VALUES (1,'legacy-teacher','Teacher','synthetic-teacher-pin-hash','2025-01-01','2025-01-02');
INSERT INTO students (id,academy_id,name,school,grade,pin,parent_phone,status,created_at,updated_at)
    VALUES (1,10,'Student','School','Grade 1','synthetic-student-pin-hash','010-0000-1234',
            'ACTIVE','2025-01-01','2025-01-02');
INSERT INTO student_consents (id,student_id,signer_type,consent_version,consented_at,token)
    VALUES (1,1,'PARENT','v1','2025-01-03','legacy-parent-consent');
'''
LEGACY_COLUMNS = {
    'teachers': 'id,username,name,pin,created_at,updated_at',
    'students': 'id,academy_id,name,school,grade,pin,parent_phone,status,created_at,updated_at',
    'student_consents': 'id,student_id,signer_type,consent_version,consented_at,token',
}


class KakaoPrivacyCompatibilityTest(unittest.TestCase):
    container = None

    @classmethod
    def setUpClass(cls):
        if cls.container is None:
            raise unittest.SkipTest('Run this script directly with --container and an isolated test container.')
        require_isolated_container(cls.container)

    def command(self, db=None, unbuffered=False):
        args = ['docker', 'exec', '-i', self.container, 'mysql', '-uroot', '--batch', '--skip-column-names']
        if unbuffered:
            args.append('--unbuffered')
        if db:
            args.append(db)
        return args

    def sql(self, query, db=None, check=True):
        result = subprocess.run(self.command(db), input=query, text=True, capture_output=True, timeout=20)
        if check and result.returncode:
            self.fail(result.stderr)
        return result

    def value(self, query, db):
        return self.sql(query, db).stdout.strip()

    def database(self, guardian_migration=True):
        db = 'kakao_privacy_test_' + uuid.uuid4().hex
        self.sql(f'CREATE DATABASE {db}')
        self.addCleanup(self.sql, f'DROP DATABASE IF EXISTS {db}')
        self.sql(BASE_SCHEMA, db)
        for migration in FORWARD if guardian_migration else FORWARD[:-1]:
            self.sql(migration, db)
        return db

    def account(self, db):
        self.sql("INSERT INTO accounts(id,status,created_at,updated_at) "
                 "VALUES(10,'ACTIVE','2025-01-01','2025-01-01')", db)

    def test_all_six_migrations_preserve_existing_identity_and_consent_rows(self):
        db = 'kakao_privacy_test_' + uuid.uuid4().hex
        self.sql(f'CREATE DATABASE {db}')
        self.addCleanup(self.sql, f'DROP DATABASE IF EXISTS {db}')
        self.sql(BASE_SCHEMA, db)
        before = {table: self.value(f'SELECT {columns} FROM {table} ORDER BY id', db)
                  for table, columns in LEGACY_COLUMNS.items()}

        for migration in FORWARD:
            self.sql(migration, db)

        for table, columns in LEGACY_COLUMNS.items():
            self.assertEqual(self.value(f'SELECT {columns} FROM {table} ORDER BY id', db), before[table], table)
        self.assertEqual(self.value('SELECT account_id IS NULL,withdrawn_at IS NULL FROM students', db), '1\t1')
        self.assertEqual(self.value('SELECT account_id IS NULL FROM teachers', db), '1')
        self.assertEqual(self.value('SELECT account_id IS NULL,consent_method IS NULL,minimum_age_confirmed IS NULL '
                                    'FROM student_consents', db), '1\t1\t1')
        self.assertEqual(self.value('SELECT COUNT(*) FROM guardian_account_lifecycles', db), '0')

    def test_legacy_explicit_column_inserts_updates_and_reads_still_work(self):
        db = self.database()
        self.sql("""
INSERT INTO teachers(username,name,pin,created_at,updated_at)
    VALUES('new-legacy-teacher','New teacher','old-format-teacher-pin',NOW(6),NOW(6));
INSERT INTO students(academy_id,name,school,grade,pin,parent_phone,status,created_at,updated_at)
    VALUES(10,'New student','School','Grade 2','old-format-student-pin','010-0000-5678','ACTIVE',NOW(6),NOW(6));
INSERT INTO student_consents(student_id,signer_type,consent_version,consented_at,token)
    VALUES(2,'PARENT','v1',NOW(6),'new-legacy-parent-consent');
UPDATE teachers SET pin='changed-teacher-pin' WHERE id=1;
UPDATE students SET pin='changed-student-pin',grade='Grade 3' WHERE id=1;
""", db)
        self.assertEqual(self.value("SELECT id,pin FROM teachers WHERE username='legacy-teacher'", db),
                         '1\tchanged-teacher-pin')
        self.assertEqual(self.value('SELECT id,pin,grade FROM students WHERE id=1', db),
                         '1\tchanged-student-pin\tGrade 3')
        self.assertEqual(self.value('SELECT account_id IS NULL,withdrawn_at IS NULL FROM students WHERE id=2', db),
                         '1\t1')
        self.assertEqual(self.value('SELECT COUNT(*) FROM student_consents', db), '2')

    def test_nullable_operator_scope_preserves_existing_academy_queue_and_old_inserts(self):
        db = self.database(guardian_migration=False)
        self.sql("INSERT INTO kakao_unlink_jobs(id,academy_id,provider_subject,created_at,attempts,last_failure) "
                 "VALUES(1,10,'legacy-kakao-subject','2025-01-01',2,'NOT_CONFIGURED')", db)
        before = self.value('SELECT id,academy_id,provider_subject,created_at,attempts,last_failure '
                            'FROM kakao_unlink_jobs', db)
        self.sql(FORWARD[-1], db)
        self.assertEqual(self.value('SELECT id,academy_id,provider_subject,created_at,attempts,last_failure '
                                    'FROM kakao_unlink_jobs WHERE id=1', db), before)
        self.sql("INSERT INTO kakao_unlink_jobs(academy_id,provider_subject,created_at) "
                 "VALUES(10,'new-academy-subject',NOW(6)),(NULL,'operator-subject',NOW(6))", db)
        self.assertEqual(self.value('SELECT COUNT(*) FROM kakao_unlink_jobs WHERE academy_id=10', db), '2')
        self.assertEqual(self.value('SELECT COUNT(*) FROM kakao_unlink_jobs WHERE academy_id IS NULL', db), '1')

    def test_lifecycle_unique_account_fk_and_new_generation_are_enforced(self):
        db = self.database()
        self.account(db)
        self.sql('INSERT INTO guardian_account_lifecycles(account_id,last_used_at,created_at) '
                 'VALUES(10,NOW(6),NOW(6))', db)
        first = self.value('SELECT id FROM guardian_account_lifecycles WHERE account_id=10', db)
        duplicate = self.sql('INSERT INTO guardian_account_lifecycles(account_id,created_at) VALUES(10,NOW(6))',
                             db, check=False)
        self.assertNotEqual(duplicate.returncode, 0)
        self.assertIn('uk_guardian_lifecycle_account', duplicate.stderr)
        orphan = self.sql('INSERT INTO guardian_account_lifecycles(account_id,created_at) VALUES(999,NOW(6))',
                         db, check=False)
        self.assertNotEqual(orphan.returncode, 0)
        self.assertIn('fk_guardian_lifecycle_account', orphan.stderr)
        referenced = self.sql('DELETE FROM accounts WHERE id=10', db, check=False)
        self.assertNotEqual(referenced.returncode, 0)
        self.assertIn('fk_guardian_lifecycle_account', referenced.stderr)
        self.sql('DELETE FROM guardian_account_lifecycles WHERE account_id=10; '
                 'INSERT INTO guardian_account_lifecycles(account_id,created_at) VALUES(10,NOW(6))', db)
        self.assertGreater(int(self.value('SELECT id FROM guardian_account_lifecycles WHERE account_id=10', db)),
                           int(first))

    def test_long_transaction_blocks_alter_and_failed_file_is_not_fully_rolled_back(self):
        db = self.database(guardian_migration=False)
        self.sql("INSERT INTO kakao_unlink_jobs(academy_id,provider_subject,created_at) "
                 "VALUES(10,'locked-legacy-subject',NOW(6))", db)
        holder = subprocess.Popen(self.command(db, unbuffered=True), stdin=subprocess.PIPE,
                                  stdout=subprocess.PIPE, stderr=subprocess.PIPE, text=True)
        try:
            holder.stdin.write("START TRANSACTION; SELECT COUNT(*) FROM kakao_unlink_jobs; SELECT 'LOCK_READY';\n")
            holder.stdin.flush()
            # Readiness is acknowledged by MySQL only after SELECT holds its transaction metadata lock.
            self.assertEqual(holder.stdout.readline().strip(), '1')
            self.assertEqual(holder.stdout.readline().strip(), 'LOCK_READY')
            failed = self.sql('SET SESSION lock_wait_timeout=1; ' + FORWARD[-1], db, check=False)
            self.assertNotEqual(failed.returncode, 0)
            self.assertIn('1205', failed.stderr)
            self.assertEqual(self.value("SELECT IS_NULLABLE FROM information_schema.columns "
                                        "WHERE table_schema=DATABASE() AND table_name='kakao_unlink_jobs' "
                                        "AND column_name='academy_id'", db), 'NO')
            # CREATE TABLE precedes ALTER and remains committed: never blindly replay the entire file.
            self.assertEqual(self.value("SELECT COUNT(*) FROM information_schema.tables "
                                        "WHERE table_schema=DATABASE() AND table_name='guardian_account_lifecycles'", db), '1')
            self.assertEqual(self.value("SELECT provider_subject FROM kakao_unlink_jobs WHERE academy_id=10", db),
                             'locked-legacy-subject')
            holder.stdin.write('COMMIT;\n')
            holder.stdin.flush()
            holder.stdin.close()
            holder.wait(timeout=5)
            self.assertEqual(holder.returncode, 0)
            self.sql('ALTER TABLE kakao_unlink_jobs MODIFY COLUMN academy_id BIGINT NULL', db)
            self.assertEqual(self.value("SELECT IS_NULLABLE FROM information_schema.columns "
                                        "WHERE table_schema=DATABASE() AND table_name='kakao_unlink_jobs' "
                                        "AND column_name='academy_id'", db), 'YES')
        finally:
            if holder.poll() is None:
                holder.terminate()
                holder.wait(timeout=5)
            for stream in (holder.stdin, holder.stdout, holder.stderr):
                if stream and not stream.closed:
                    stream.close()


def require_isolated_container(container):
    result = subprocess.run(['docker', 'inspect', container], text=True, capture_output=True, check=True, timeout=10)
    config = json.loads(result.stdout)[0]
    if (config['Name'] != '/' + TEST_CONTAINER
            or config['Config'].get('Labels', {}).get('codex.task') != 'kakao-release-verification'
            or config['HostConfig']['NetworkMode'] != 'none'
            or config['HostConfig'].get('PortBindings')
            or '/var/lib/mysql' not in config['HostConfig'].get('Tmpfs', {})):
        raise SystemExit('Refusing to run: expected the explicitly named, labeled, network-isolated tmpfs test container.')


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--container', required=True, choices=[TEST_CONTAINER])
    args, remaining = parser.parse_known_args()
    require_isolated_container(args.container)
    KakaoPrivacyCompatibilityTest.container = args.container
    subprocess.run(['docker', 'exec', args.container, 'mysqladmin', '-uroot', 'ping'], check=True, timeout=10)
    version = subprocess.run(['docker', 'exec', args.container, 'mysql', '-uroot', '--batch', '--skip-column-names',
                              '-e', 'SELECT VERSION()'], check=True, text=True, capture_output=True, timeout=10)
    print('Synthetic compatibility test on MySQL ' + version.stdout.strip(), flush=True)
    unittest.main(argv=['test_kakao_privacy_compatibility.py'] + remaining, verbosity=2)
