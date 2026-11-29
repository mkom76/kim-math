import importlib.util
from pathlib import Path
import unittest
from unittest.mock import patch

spec=importlib.util.spec_from_file_location('workbook_check',Path(__file__).parents[1]/'workbook-live-check.py')
check=importlib.util.module_from_spec(spec);spec.loader.exec_module(check)

class WorkbookCheckTests(unittest.TestCase):
    def test_only_expected_task_and_bounded_cipher_parts_are_allowed(self):
        check.validate_packet({'task':check.TASK,'phase':'stage','index':0})
        for packet in ({'task':'other','phase':'run'},{'task':check.TASK,'phase':'stage','index':14},
                       {'task':check.TASK,'phase':'stage','index':True},{'task':check.TASK,'phase':'delete'}):
            with self.assertRaises(RuntimeError):check.validate_packet(packet)

    def test_wrong_server_revision_stops_before_any_ai_request(self):
        with patch.object(check,'run',return_value=b'wrong'),patch.object(check,'request_api') as api:
            with self.assertRaises(RuntimeError):check.guard()
            api.assert_not_called()

    def test_redirects_never_receive_the_production_api_key(self):
        self.assertIsNone(check.NoRedirect().redirect_request(None,None,None,None,None,None))

    def test_stage_rejects_oversized_input_before_writing(self):
        with patch.object(check,'work_guard'),patch.object(check,'private_file') as write:
            with self.assertRaises(RuntimeError):check.stage({'index':0,'blob':check.base64.b64encode(b'x'*43001).decode()})
            write.assert_not_called()

    def test_fixed_workbook_and_generation_bound_are_present(self):
        self.assertEqual(check.PARTS,14)
        self.assertEqual(check.WORK.name,check.TASK)
        self.assertEqual(len(check.PAYLOAD_SHA),64)
        self.assertNotIn('mysql',check.WORK.parts)
