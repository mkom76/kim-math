"""Shared layout for the reviewed two-column HWPX stationery."""
import copy
import io
import os
from pathlib import Path
import xml.etree.ElementTree as ET

P = '{http://www.hancom.co.kr/hwpml/2011/paragraph}'
H = '{http://www.hancom.co.kr/hwpml/2011/head}'


def named_cover(raw, name):
    from PIL import Image, ImageDraw, ImageFont
    if not name.strip() or any(ord(c) < 32 for c in name):
        raise ValueError('표지에 넣을 이름을 확인하세요.')
    with Image.open(io.BytesIO(raw)) as base:
        if base.size != (4962, 7017):
            raise ValueError('이름 칸이 확인된 표지 양식이 필요합니다.')
        # Only draw in the first field. Never write to the template or a shared buffer.
        image = base.convert('RGB')
    draw = ImageDraw.Draw(image)
    font_path = Path(os.environ.get('WINDIR', 'C:/Windows'))/'Fonts'/'malgunbd.ttf'
    for size in range(126, 38, -2):
        font = ImageFont.truetype(str(font_path), size)
        x0, y0, x1, y1 = draw.textbbox((0, 0), name, font=font)
        if x1-x0 <= 1570 and y1-y0 <= 158:
            draw.text((2900-x0, 793-(y0+y1)//2), name, fill='#152434', font=font)
            break
    else:
        raise ValueError('이름이 표지 칸보다 깁니다.')
    result = io.BytesIO()
    image.save(result, format='PNG', compress_level=2)
    return result.getvalue()


def fresh(element):
    root = copy.deepcopy(element)
    for parent in root.iter():
        for line in parent.findall(P+'linesegarray'):
            parent.remove(line)
    return root


def front(section, title, name):
    cover, heading = fresh(section[0]), fresh(section[1])
    heading.set('pageBreak','0')
    for text in heading.iter(P+'t'):
        if text.text:
            text.text = text.text.replace('실전모의고사 2회차',title).replace('실전모의고사 2회',title.replace('회차','회'))
    cell = list(heading.iter(P+'tc'))[1]
    para = cell.find('.//'+P+'p')
    run = para.find(P+'run')
    if run is None:
        run = ET.SubElement(para,P+'run')
    label = run.find(P+'t')
    if label is None:
        label = ET.SubElement(run,P+'t')
    label.text = name
    for run in cell.iter(P+'run'):
        run.set('charPrIDRef','11')
    return cover, heading


def analysis(section):
    panel = fresh(section[22])
    pic = panel.find('.//'+P+'pic')
    pic.find(P+'sz').attrib.update(width='29500', height='29495')
    pic.find(P+'pos').attrib.update(vertRelTo='PARA', horzRelTo='PARA', vertOffset='0', horzOffset='0')
    return panel


def study_box(element):
    box = fresh(element)
    table = box.find('.//'+P+'tbl')
    table.find(P+'sz').set('width','29500')
    table.find(P+'outMargin').set('left','0')
    for size in table.iter(P+'cellSz'):
        size.set('width','29500')
    return box


def unique_ids(root):
    counter = 2000000000
    for obj in root.iter():
        if 'zOrder' in obj.attrib:
            counter += 1
            obj.attrib.update(id=str(counter),zOrder=str(counter))
