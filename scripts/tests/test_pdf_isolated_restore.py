import copy
import gzip
import importlib.util
import io
import json
from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch

spec = importlib.util.spec_from_file_location('isolated_ops', Path(__file__).parents[1] / 'homework-pdf-production.py')
ops = importlib.util.module_from_spec(spec)
spec.loader.exec_module(ops)


class IsolatedRestoreTests(unittest.TestCase):
    def info(self, path):
        return {'Id': 'a' * 64, 'Name': '/km-pdf-limits-verify-' + 'b' * 24,
                'Config': {'Labels': {'kim-math.pdf-restore': 'b' * 24}},
                'HostConfig': {'NetworkMode': 'none', 'Memory': 320*1024**2, 'MemorySwap': 320*1024**2,
                               'PortBindings': {}, 'RestartPolicy': {'Name': 'no'}},
                'Mounts': [{'Type': 'bind', 'Source': str(path), 'Destination': '/var/lib/mysql'}]}

    def test_cleanup_guard_rejects_production_identity_network_and_wrong_mount(self):
        path = Path('/backup/work/data')
        good = self.info(path)
        args = ('km-pdf-limits-verify-' + 'b'*24, 'a'*64, 'b'*24, path)
        ops.isolated_container_guard(good, *args)
        for field, value in [('NetworkMode','bridge'), ('Memory',448*1024**2), ('PortBindings',{'3306/tcp':[{}]})]:
            bad = copy.deepcopy(good);bad['HostConfig'][field] = value
            with self.assertRaises(RuntimeError):ops.isolated_container_guard(bad,*args)
        bad = copy.deepcopy(good);bad['Name'] = '/kim-math-mysql'
        with self.assertRaises(RuntimeError):ops.isolated_container_guard(bad,*args)
        bad = copy.deepcopy(good);bad['Mounts'][0]['Source'] = '/production/mysql'
        with self.assertRaises(RuntimeError):ops.isolated_container_guard(bad,*args)

    def test_low_memory_stops_before_container_or_database_work(self):
        with patch.object(ops,'available_memory_bytes',return_value=575*1024**2), patch.object(ops,'sql') as sql, patch.object(ops,'run') as run:
            with self.assertRaisesRegex(RuntimeError,'Insufficient resources'):
                ops.isolated_limits_restore(Path('/backup/file.sql.gz'),b'ALTER TABLE x;')
            run.assert_not_called();sql.assert_not_called()

    def test_restore_and_migration_use_only_new_container_and_cleanup_exact_work_directory(self):
        self.exercise()

    def test_checksum_mismatch_still_removes_only_owned_container_and_never_runs_production_ddl(self):
        self.exercise(changed=True)

    def exercise(self, changed=False):
        with tempfile.TemporaryDirectory() as temporary:
            root = Path(temporary);directory = root/'backup-set';directory.mkdir()
            backup = directory/'database.sql.gz'
            with gzip.open(backup,'wb') as stream:stream.write(b'CREATE TABLE t(id INT);\n-- Dump completed on today\n')
            nonce='b'*24;name='km-pdf-limits-verify-'+nonce
            state={'migrated':False};commands=[];statements=[]
            def run(args,data=None,timeout=60):
                commands.append(args)
                if args[:2]==['docker','create']:
                    self.assertIn('--network',args);self.assertEqual(args[args.index('--network')+1],'none')
                    self.assertEqual(args[args.index('--memory')+1],'320m')
                    self.assertNotIn('kim-math-mysql',args)
                    return 'a'*64
                if data and b'ALTER TABLE' in data:state['migrated']=True
                return ''
            def inspect(container,expression):
                if container=='kim-math-mysql':
                    return 'sha256:'+'c'*64 if expression=='{{.Image}}' else '1'
                self.assertEqual(container,name)
                if expression=='{{.State.Running}}':return 'true'
                if expression=='{{.State.OOMKilled}}':return 'false'
                return json.dumps(self.info(directory/('restore-'+nonce)/'data'))
            def sql(statement,container='kim-math-mysql',database=None):
                statements.append((container,statement))
                if container=='kim-math-mysql':
                    self.assertTrue(statement.startswith('SELECT COUNT(*)'))
                    return '2'
                self.assertEqual(container,name)
                if statement=='SELECT DATABASE();':return 'kim_math_validation'
                if 'SELECT TABLE_NAME' in statement:return 'homework_pdf_imports\nhomework_pdf_questions'
                if statement.startswith('CHECK TABLE '):
                    return 'validation.homework_pdf_imports\tcheck\tstatus\tOK\nvalidation.homework_pdf_questions\tcheck\tstatus\tOK'
                if statement.startswith('CHECKSUM TABLE '):
                    return 'validation.homework_pdf_imports\t'+('2' if changed and state['migrated'] else '1')+'\nvalidation.homework_pdf_questions\t3'
                if 'CHECK_CONSTRAINTS' in statement:
                    pages,size,questions=('100','52428800','300') if state['migrated'] else ('20','8388608','60')
                    return f'homework_pdf_imports\tck_pdf_import_pages\t(page_count between 1 and {pages})\tYES\n' \
                           f'homework_pdf_imports\tck_pdf_import_size\t(file_size between 5 and {size})\tYES\n' \
                           f'homework_pdf_questions\tck_pdf_question_position\t(position between 1 and {questions})\tYES'
                raise AssertionError(statement)
            class Process:
                def __init__(self):self.stdin=io.BytesIO()
                def wait(self,timeout=None):return 0
                def poll(self):return 0
            def popen(args,**kwargs):
                self.assertEqual(args[:4],['docker','exec','-i',name]);return Process()
            with patch.object(ops,'BACKUPS',root),patch.object(ops,'limits_restore_resources'),patch.object(ops.secrets,'token_hex',return_value=nonce), \
                    patch.object(ops,'run',side_effect=run),patch.object(ops,'inspect',side_effect=inspect),patch.object(ops,'sql',side_effect=sql), \
                    patch.object(ops.subprocess,'Popen',side_effect=popen):
                if changed:
                    with self.assertRaisesRegex(RuntimeError,'checksums changed'):ops.isolated_limits_restore(backup,b'ALTER TABLE synthetic;')
                else:ops.isolated_limits_restore(backup,b'ALTER TABLE synthetic;')
            self.assertTrue(state['migrated'])
            self.assertIn(['docker','rm','--force','--volumes',name],commands)
            self.assertFalse((directory/('restore-'+nonce)).exists())
            self.assertTrue(backup.exists())

    def test_unproven_old_restore_is_never_deleted(self):
        with patch.object(ops,'sql',return_value='kim_math\t0\t1') as sql:
            with self.assertRaises(RuntimeError):ops.cleanup_failed_restore()
            self.assertTrue(all(call.args[0].startswith('SELECT ') for call in sql.call_args_list))

    def test_verified_old_restore_cleanup_is_limited_to_its_nonce(self):
        nonce='d'*24;database='km_pdf_verify_'+nonce;user='pdfv_'+nonce
        start=int(ops.datetime.fromisoformat('2026-11-29T06:00:35+00:00').timestamp())
        grants=f'GRANT USAGE ON *.* TO `{user}`@`localhost`\nGRANT ALL PRIVILEGES ON `{database}`.* TO `{user}`@`localhost`'
        with patch.object(ops,'sql',side_effect=[f'{database}\t{start}\t{start+1}',grants,'']) as sql:
            ops.cleanup_failed_restore()
            self.assertEqual(sql.call_args.args[0],f"DROP DATABASE `{database}`; DROP USER '{user}'@'localhost';")
