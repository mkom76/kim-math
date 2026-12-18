"""Create one isolated HWPX per student from a verified local template and leased PNG pairs."""
import base64
import copy
import hashlib
import io
import struct
import xml.etree.ElementTree as ET
import zipfile
import maker
import notebook_layout as layout
from notebook_study import StudyBank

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


def picture(proto, key, index, png):
    if png[:8] != b'\x89PNG\r\n\x1a\n' or png[12:16] != b'IHDR':
        raise ValueError('VALIDATION_FAILED')
    w, h = struct.unpack('>II', png[16:24])
    if not (0 < w <= 3000 and 0 < h <= 2700):
        raise ValueError('VALIDATION_FAILED')
    scale = min(29500 / w, 61000 / h, 55)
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


def unnumbered(png, margin):
    """Discard only the dedicated output-number gutter before adding native endnotes."""
    if not margin:
        return png
    from PIL import Image
    with Image.open(io.BytesIO(png)) as image:
        if image.format!='PNG' or not 0 < margin < image.width or image.width>3000 or image.height>2700:
            raise ValueError('VALIDATION_FAILED')
        result = io.BytesIO()
        image.crop((margin,0,image.width,image.height)).save(result,format='PNG')
        return result.getvalue()


def endnote(run, number):
    ctrl = ET.SubElement(run,P+'ctrl')
    note = ET.SubElement(ctrl,P+'endNote',number=str(number),suffixChar='46',instId=str(1800000000+number))
    body = ET.SubElement(note,P+'subList',id='',textDirection='HORIZONTAL',lineWrap='BREAK',
                         vertAlign='TOP',linkListIDRef='0',linkListNextIDRef='0',
                         textWidth='0',textHeight='0',hasTextRef='0',hasNumRef='0')
    label = paragraph(body)
    auto = ET.SubElement(ET.SubElement(label,P+'ctrl'),P+'autoNum',num=str(number),numType='ENDNOTE')
    ET.SubElement(auto,P+'autoNumFormat',type='DIGIT',userChar='',prefixChar='',suffixChar='.',supscript='0')
    ET.SubElement(label,P+'t')
    ET.SubElement(run,P+'t')
    return body


def document(raw, student, fetch, bank=None):
    bank = bank or StudyBank(raw)
    with zipfile.ZipFile(io.BytesIO(raw)) as z:
        parts = {n:z.read(n) for n in z.namelist() if not n.startswith('Preview/')}
    for _, ns in ET.iterparse(io.BytesIO(parts['Contents/header.xml']), events=['start-ns']):
        ET.register_namespace(*ns)
    manifest = ET.fromstring(parts['Contents/content.hpf'])
    mf = manifest.find('{*}manifest')
    item_tag = mf[0].tag
    source = ET.fromstring(parts['Contents/section0.xml'])
    proto = source[22].find('.//'+P+'pic')
    dst = ET.Element(source.tag,source.attrib)
    header = ET.fromstring(bank.header)
    # The original exam's question marker is 17pt italic. Its numeric style ID
    # belongs to the exam file, so create a local style in this template.
    chars = header.find('.//'+layout.H+'charProperties')
    marker_style = copy.deepcopy(next(c for c in chars if c.get('id')=='0'))
    marker_id = str(max(int(c.get('id')) for c in chars)+1)
    marker_style.attrib.update(id=marker_id,height='1700')
    if marker_style.find(layout.H+'italic') is None:
        marker_style.insert(5, ET.Element(layout.H+'italic'))
    chars.append(marker_style)
    chars.set('itemCnt',str(len(chars)))
    props = header.find('.//'+layout.H+'paraProperties')
    spacers = {}
    for height in (700,1100):
        prop = copy.deepcopy(next(x for x in props if x.get('id')=='6'))
        ident = str(max(int(x.get('id')) for x in props)+1)
        prop.set('id',ident)
        for spacing in prop.iter(layout.H+'lineSpacing'):
            spacing.attrib.update(type='FIXED',value=str(height))
        props.append(prop)
        spacers[height] = ident
    props.set('itemCnt',str(len(props)))

    def space(height, page=False, column=False):
        run = paragraph(dst,new_page=page)
        dst[-1].attrib.update(paraPrIDRef=spacers[height],columnBreak=str(int(column)))
        ET.SubElement(run,P+'t')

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
        if number == 1:
            title = pair.get('title') or '시험'
            cover, heading = layout.front(source,title,student['name'])
            dst.extend([cover,heading])
            marker = ET.SubElement(heading,P+'run',charPrIDRef='0')
        else:
            if (pair.get('title') or '시험') != title:
                raise ValueError('VALIDATION_FAILED')
            space(1100,page=True)
            marker = paragraph(dst)
        marker.set('charPrIDRef',marker_id)
        body = endnote(marker,number)
        for side, kind in enumerate(['question','solution']):
            png = unnumbered(base64.b64decode(pair[kind],validate=True),pair.get(kind+'Margin'))
            size += len(png)
            if size > 48*1024*1024:
                raise ValueError('VALIDATION_FAILED')
            key = f'nb{kind}{number}'
            path = 'BinData/'+key+'.png'
            parts[path] = png
            ET.SubElement(mf,item_tag,{'id':key,'href':path,'media-type':'image/png','isEmbeded':'1'})
            run = paragraph(body if side else dst)
            run.append(picture(proto,key,number*2+side,png))
            ET.SubElement(run,P+'t')
        space(1100,column=True)
        dst.append(layout.analysis(source))
        for box in bank.boxes(pair.get('typePath') or []):
            space(700)
            dst.append(box)
    layout.unique_ids(dst)
    parts['Contents/header.xml'] = ET.tostring(header,encoding='utf-8',xml_declaration=True)
    parts['Contents/section0.xml'] = ET.tostring(dst,encoding='utf-8',xml_declaration=True)
    parts['Contents/content.hpf'] = ET.tostring(manifest,encoding='utf-8',xml_declaration=True)
    parts['BinData/image1.png'] = layout.named_cover(parts['BinData/image1.png'],student['name'])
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
    bank = StudyBank(raw)
    students = claim['snapshot']['students']
    with zipfile.ZipFile(destination, 'w', zipfile.ZIP_DEFLATED) as archive:
        for index, student in enumerate(students):
            name = maker.safe_name(student['name'])
            def fetch(number):
                return client.call(f"/{claim['id']}/images/{index}/{number}", None, claim['leaseToken'])
            data = document(raw, student, fetch, bank)
            archive.writestr(f'{index+1:02d}_{name}_오답노트.hwpx', data)
            if destination.stat().st_size > 50*1024*1024:
                raise ValueError('VALIDATION_FAILED')
