"""Create one isolated HWPX per student from a verified local template and leased PNG pairs."""
import base64
import copy
import hashlib
import io
import struct
import xml.etree.ElementTree as ET
import zipfile
import maker

P = '{http://www.hancom.co.kr/hwpml/2011/paragraph}'


def template():
    for config in sorted(maker.PACKAGES.glob('*/package.json')):
        expected = maker.read_json(config)['hashes'].get('template.hwpx')
        if expected:
            data = config.with_name('template.hwpx').read_bytes()
            if hashlib.sha256(data).hexdigest() != expected:
                raise ValueError('MATERIAL_MISSING')
            return data
    return None


def paragraph(root, text='', new_page=False):
    p = ET.SubElement(root, P+'p', id='0', paraPrIDRef='0', styleIDRef='0',
                      pageBreak=str(int(new_page)), columnBreak='0', merged='0')
    run = ET.SubElement(p, P+'run', charPrIDRef='0')
    if text:
        ET.SubElement(run, P+'t').text = text
    return run


def section(raw, title):
    source = ET.fromstring(raw)
    root = ET.Element(source.tag, source.attrib)
    run = paragraph(root)
    run.append(copy.deepcopy(source.find('.//'+P+'secPr')))
    cols = copy.deepcopy(source.find('.//'+P+'colPr'))
    cols.set('colCount', '1')
    for child in list(cols):
        cols.remove(child)
    ET.SubElement(run, P+'ctrl').append(cols)
    ET.SubElement(run, P+'t').text = title
    return root


def picture(proto, key, index, png):
    if png[:8] != b'\x89PNG\r\n\x1a\n' or png[12:16] != b'IHDR':
        raise ValueError('VALIDATION_FAILED')
    w, h = struct.unpack('>II', png[16:24])
    if not (0 < w <= 3000 and 0 < h <= 2700):
        raise ValueError('VALIDATION_FAILED')
    scale = min(49000 / w, 61000 / h, 55)
    width, height = round(w * scale), round(h * scale)
    pic = copy.deepcopy(proto)
    pic.set('id', str(1700000000 + index))
    pic.set('zOrder', str(index + 10))
    pic.find('.//{*}img').set('binaryItemIDRef', key)
    for name in ['orgSz', 'sz']:
        pic.find(P+name).attrib.update(width=str(width), height=str(height))
    pic.find(P+'pos').attrib.update(vertOffset='0', horzOffset='0', vertRelTo='PARA', horzRelTo='PARA')
    pic.find(P+'imgDim').attrib.update(dimwidth=str(w*75), dimheight=str(h*75))
    pic.find(P+'imgClip').attrib.update(left='0', top='0', right=str(w*75), bottom=str(h*75))
    for pt, (x, y) in zip(pic.find(P+'imgRect'), [(0,0),(width,0),(width,height),(0,height)]):
        pt.attrib.update(x=str(x), y=str(y))
    comment = pic.find(P+'shapeComment')
    if comment is not None:
        comment.text = key
    return pic


def document(raw, student, fetch):
    with zipfile.ZipFile(io.BytesIO(raw)) as z:
        parts = {n:z.read(n) for n in z.namelist() if not n.startswith('Preview/')}
    for _, ns in ET.iterparse(io.BytesIO(parts['Contents/header.xml']), events=['start-ns']):
        ET.register_namespace(*ns)
    manifest = ET.fromstring(parts['Contents/content.hpf'])
    mf = manifest.find('{*}manifest')
    item_tag = mf[0].tag
    paths = ['Contents/section0.xml', 'Contents/section1.xml']
    proto = ET.fromstring(parts[paths[0]])[22].find('.//'+P+'pic')
    sections = [section(parts[path], student['name']+'  ·  '+label)
                for path, label in zip(paths, ['오답노트', '정답과 해설'])]
    if not student['questions']:
        raise ValueError('VALIDATION_FAILED')
    size = 0
    seen = set()
    for number, question in enumerate(student['questions'], 1):
        if number != question['number'] or question['questionId'] in seen:
            raise ValueError('VALIDATION_FAILED')
        seen.add(question['questionId'])
        pair = fetch(number)
        if pair['number'] != number:
            raise ValueError('VALIDATION_FAILED')
        for side, kind in enumerate(['question', 'solution']):
            png = base64.b64decode(pair[kind], validate=True)
            size += len(png)
            if size > 48*1024*1024:
                raise ValueError('VALIDATION_FAILED')
            key = f'nb{kind}{number}'
            path = 'BinData/'+key+'.png'
            parts[path] = png
            ET.SubElement(mf, item_tag, {'id':key, 'href':path, 'media-type':'image/png', 'isEmbeded':'1'})
            run = paragraph(sections[side], new_page=number>1)
            run.append(picture(proto, key, number*2+side, png))
            ET.SubElement(run, P+'t')
    for path, root in zip(paths+['Contents/content.hpf'], sections+[manifest]):
        parts[path] = ET.tostring(root, encoding='utf-8', xml_declaration=True)
    out = io.BytesIO()
    with zipfile.ZipFile(out, 'w', zipfile.ZIP_DEFLATED) as z:
        z.writestr('mimetype', parts.pop('mimetype'), compress_type=zipfile.ZIP_STORED)
        for path, data in parts.items():
            z.writestr(path, data)
    return out.getvalue()


def produce(client, claim, destination):
    raw = template()
    if not raw:
        raise ValueError('MATERIAL_MISSING')
    students = claim['snapshot']['students']
    with zipfile.ZipFile(destination, 'w', zipfile.ZIP_DEFLATED) as archive:
        for index, student in enumerate(students):
            name = maker.safe_name(student['name'])
            def fetch(number):
                return client.call(f"/{claim['id']}/images/{index}/{number}", None, claim['leaseToken'])
            data = document(raw, student, fetch)
            archive.writestr(f'{index+1:02d}_{name}_오답노트.hwpx', data)
            if destination.stat().st_size > 50*1024*1024:
                raise ValueError('VALIDATION_FAILED')
