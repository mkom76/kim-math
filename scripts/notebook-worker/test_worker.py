import json, os, tempfile, unittest, uuid, zipfile
from pathlib import Path
from unittest.mock import patch
import worker, maker

class WorkerTests(unittest.TestCase):
    def test_masked_and_page_text_cannot_be_saved_as_token(self):
        valid=str(uuid.uuid4())+'.'+'a'*43
        self.assertEqual(worker.checked_token(' '+valid+' '),valid)
        for value in ('•'*80, 'page text', '', valid+' extra'):
            with self.assertRaises(ValueError):worker.checked_token(value)

    def test_url_credentials_and_insecure_remote_blocked(self):
        for url in ('http://remote.example','https://user:pass@example.com','https://example.com?key=x'):
            with self.assertRaises(ValueError):worker.checked_url(url)
        self.assertEqual(worker.checked_url('http://127.0.0.1:8080',True),'http://127.0.0.1:8080')
    def test_dpapi_roundtrip(self):
        if os.name!='nt':self.skipTest('Windows only')
        self.assertEqual(worker.protect(worker.protect(b'test-only-token'),True),b'test-only-token')
    def test_lost_material_reports_failure_without_upload(self):
        calls=[]
        class Client:
            def call(self,*args):calls.append(args)
        claim={'id':str(uuid.uuid4()),'leaseToken':str(uuid.uuid4()),'snapshot':{'exam_id':289,'students':[{'package_id':'missing','package_version':'x'}]}}
        worker.process(Client(),claim)
        self.assertEqual(calls[0][0],'/'+claim['id']+'/fail');self.assertEqual(calls[0][1],{'code':'MATERIAL_MISSING'})
    def test_approved_package_to_upload(self):
        source=os.environ.get('NOTEBOOK_TEST_PACKAGE_ROOT')
        if not source:self.skipTest('Requires local approved materials, never committed')
        with patch.object(maker,'PACKAGES',Path(source)/'packages'),tempfile.TemporaryDirectory() as tmp:
            p=worker.catalog()[0];s={'student_id':'demo','name':'가상학생','status':'submitted','package_id':p['id'],'package_version':p['version'],'questions':[{'number':14,'state':'graded','score':0,'max_score':4},{'number':21,'state':'graded','score':2,'max_score':4}]}
            claim={'id':str(uuid.uuid4()),'leaseToken':str(uuid.uuid4()),'snapshot':{'schema_version':1,'exam_id':p['examId'],'students':[s]}}
            calls=[]
            class Client:
                def call(self,*args):calls.append(args)
            worker.process(Client(),claim)
            self.assertTrue(calls[-1][0].endswith('/artifact'))
            import io
            with zipfile.ZipFile(io.BytesIO(calls[-1][1])) as z:
                self.assertIsNone(z.testzip());self.assertEqual(len(z.namelist()),1)
            s['package_version']='b'*64
            with self.assertRaises(ValueError):worker.produce(claim,Path(tmp)/'bad.zip')

if __name__=='__main__':unittest.main()
