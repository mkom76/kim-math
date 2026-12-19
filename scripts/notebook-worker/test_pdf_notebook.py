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
            covers = []
            for path, count in zip(archive.namelist(),[2,1]):
                with zipfile.ZipFile(io.BytesIO(archive.read(path))) as z:
                    self.assertIsNone(z.testzip())
                    self.assertFalse(any(k.startswith('Preview/') for k in z.namelist()))
                    manifest=ET.fromstring(z.read('Contents/content.hpf'))
                    refs={e.get('id'):e.get('href') for e in manifest.iter() if e.get('href')}
                    covers.append(z.read('BinData/image1.png'))
                    root=ET.fromstring(z.read('Contents/section0.xml'))
                    self.assertEqual(root.find('.//{*}colPr').get('colCount'),'2')
                    self.assertEqual(sum(p.get('columnBreak')=='1' for p in root),count)
                    self.assertEqual(sum(p.get('pageBreak')=='1' for p in root),count-1)
                    notes=root.findall('.//{*}endNote')
                    self.assertEqual([n.get('number') for n in notes],[str(i+1) for i in range(count)])
                    self.assertEqual(len(root.findall('./{*}p/{*}run/{*}tbl')),2*count)
                    self.assertEqual(len(root.findall(".//{*}img[@binaryItemIDRef='image3']")),count)
                    self.assertEqual(len(root.findall(".//{*}img[@binaryItemIDRef='image1']")),1)
                    for i,note in enumerate(notes,1):
                        self.assertEqual(note.find('.//{*}img').get('binaryItemIDRef'),f'nbsolution{i}')
                    self.assertFalse(ET.fromstring(z.read('Contents/section1.xml')).findall('.//{*}pic'))
                    for kind in ['question','solution']:
                        ids=[el.get('binaryItemIDRef') for el in root.iter() if el.get('binaryItemIDRef','').startswith('nb'+kind)]
                        self.assertEqual(ids,[f'nb{kind}{j+1}' for j in range(count)])
                        for ref in ids:
                            self.assertEqual(z.read(refs[ref]),base64.b64decode(PNG))

            self.assertEqual(covers[0],covers[1])
            with patch.object(maker,'PACKAGES',Path(folder)):
                raw = pdf_notebook.template()
            with zipfile.ZipFile(io.BytesIO(raw)) as template:
                blank=template.read('BinData/image1.png')
            self.assertNotEqual(covers[0],blank)
            self.assertNotEqual(covers[0],pdf_notebook.layout.named_cover(blank,'다른학생'))

    def test_type_link_and_blank_fallback(self):
        folder = os.getenv('NOTEBOOK_TEST_FORMS')
        if not folder:
            self.skipTest('Requires local verified HWPX template')
        with patch.object(maker, 'PACKAGES', Path(folder)):
            bank = pdf_notebook.StudyBank(pdf_notebook.template())
            path = ['공통수학2','집합과 명제','명제와 절대부등식','조건의 부정과 진리집합']
            linked = list(bank.boxes(path))
            self.assertIn('진리집합', ''.join(linked[0].itertext()))
            self.assertTrue(linked[1].findall('.//{*}equation'))
            blank = list(bank.boxes([]))
            self.assertEqual([''.join(b.itertext()).strip() for b in blank], ['◆ 관련 개념', '◆ 쉬운 예제'])
            self.assertFalse(any(b.findall('.//{*}equation') for b in blank))

    def test_crops_only_the_number_gutter(self):
        from PIL import Image
        img=Image.new('RGB',(100,30),'white')
        img.putpixel((19,5),(0,0,0))
        img.putpixel((20,5),(10,40,90))
        raw=io.BytesIO()
        img.save(raw,'PNG')
        crop=Image.open(io.BytesIO(pdf_notebook.unnumbered(raw.getvalue(),20)))
        self.assertEqual((80,30),crop.size)
        self.assertEqual((10,40,90),crop.getpixel((0,5)))

    def test_no_unverified_template(self):
        with tempfile.TemporaryDirectory() as d, patch.object(maker,'PACKAGES',Path(d)):
            self.assertIsNone(pdf_notebook.template())

    def test_long_solution_keeps_scale_and_all_rows(self):
        from PIL import Image, ImageDraw
        image = Image.new('RGB', (850, 2600), 'white')
        draw = ImageDraw.Draw(image)
        for y in range(0, 2600, 100):
            draw.rectangle((0, y, 849, y+80), fill='black')
        buf = io.BytesIO()
        image.save(buf, 'PNG')
        pieces = list(pdf_notebook.solution_parts(buf.getvalue(), 34))
        self.assertEqual(len(pieces), 2)
        rows = []
        for data, scale in pieces:
            self.assertEqual(scale, 34)
            with Image.open(io.BytesIO(data)) as part:
                self.assertLessEqual(part.height * scale, 61000)
                rows.append(part.tobytes())
        self.assertEqual(b''.join(rows), image.tobytes())
        folder = os.getenv('NOTEBOOK_TEST_FORMS')
        if folder:
            with patch.object(maker,'PACKAGES',Path(folder)):
                student = dict(name='가상학생', questions=[dict(number=1,questionId=1)])
                pair = dict(number=1, question=PNG, solution=base64.b64encode(buf.getvalue()),
                            solutionUnitsPerPixel=34)
                doc = pdf_notebook.document(pdf_notebook.template(),student,lambda _:pair)
            with zipfile.ZipFile(io.BytesIO(doc)) as archive:
                root = ET.fromstring(archive.read('Contents/section0.xml'))
                note = root.find('.//{*}endNote/{*}subList')
                frame = note[0].find('.//{*}tbl')
                self.assertEqual(frame.get('pageBreak'), 'NONE')
                self.assertEqual(frame.find('{*}outMargin').get('top'), '1400')
                self.assertIsNotNone(frame.find('.//{*}autoNum'))
                self.assertIsNotNone(frame.find('.//{*}pic'))
                pics = note.findall('.//{*}pic')
                self.assertEqual(len(pics), 2)
                for i, pic in enumerate(pics):
                    if i:
                        self.assertEqual(pic.find('{*}outMargin').get('top'), '1400')
                    self.assertEqual(pic.find('{*}sz').get('width'), '28900')
                    key = pic.find('.//{*}img').get('binaryItemIDRef')
                    self.assertEqual(archive.read('BinData/'+key+'.png'), pieces[i][0])

    def test_invalid_png(self):
        with self.assertRaises(ValueError):
            pdf_notebook.picture(None,'key',1,b'not a PNG')
