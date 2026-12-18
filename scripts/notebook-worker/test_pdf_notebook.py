import base64
import io
import os
import tempfile
import unittest
import uuid
import xml.etree.ElementTree as ET
import zipfile
from pathlib import Path
from unittest.mock import patch

import maker
import worker
import pdf_notebook

PNG = 'iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNk+A8AAQUBAScY42YAAAAASUVORK5CYII='


class PdfWorkerTest(unittest.TestCase):
    def test_verified_template_and_student_isolation(self):
        folder = os.getenv('NOTEBOOK_TEST_FORMS')
        if not folder:
            self.skipTest('Requires local verified HWPX template')
        calls = []
        class Client:
            def call(self, path, data=None, lease=None, binary=False):
                calls.append((path, data, lease))
                if '/images/' in path:
                    return dict(number=int(path.split('/')[-1]), question=PNG, solution=PNG)

        claim = dict(id=str(uuid.uuid4()), leaseToken=str(uuid.uuid4()), snapshot=dict(schema_version=2,
                     students=[dict(name='가상학생', questions=[dict(number=n+1, questionId=100+n)
                                                            for n in range(count)]) for count in [2,1]]))
        with patch.object(maker,'PACKAGES',Path(folder)):
            worker.process(Client(),claim)
        self.assertEqual([c[0].split('/images/')[-1] for c in calls[:-1]],['0/1','0/2','1/1'])
        self.assertTrue(all(c[2]==claim['leaseToken'] for c in calls))
        self.assertTrue(calls[-1][0].endswith('/artifact'))
        with zipfile.ZipFile(io.BytesIO(calls[-1][1])) as archive:
            self.assertEqual(len(archive.namelist()),2)
            for path, count in zip(archive.namelist(),[2,1]):
                with zipfile.ZipFile(io.BytesIO(archive.read(path))) as z:
                    self.assertIsNone(z.testzip())
                    self.assertFalse(any(k.startswith('Preview/') for k in z.namelist()))
                    manifest=ET.fromstring(z.read('Contents/content.hpf'))
                    refs={e.get('id'):e.get('href') for e in manifest.iter() if e.get('href')}
                    for i,kind in enumerate(['question','solution']):
                        root=ET.fromstring(z.read(f'Contents/section{i}.xml'))
                        ids=[el.get('binaryItemIDRef') for el in root.iter() if el.get('binaryItemIDRef')]
                        self.assertEqual(ids,[f'nb{kind}{j+1}' for j in range(count)])
                        for ref in ids:
                            self.assertEqual(z.read(refs[ref]),base64.b64decode(PNG))

    def test_no_unverified_template(self):
        with tempfile.TemporaryDirectory() as d, patch.object(maker,'PACKAGES',Path(d)):
            self.assertIsNone(pdf_notebook.template())

    def test_invalid_png(self):
        with self.assertRaises(ValueError):
            pdf_notebook.picture(None,'key',1,b'not a PNG')
