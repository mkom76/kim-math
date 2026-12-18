"""Match only verified teaching material from this worker's class and template."""
import hashlib
import json
import xml.etree.ElementTree as ET
import maker
from notebook_layout import P, study_box

# Reviewed examples keyed by the exact leaf in the common math 2 catalogue.
EXAMPLES = {
    '유리식의 계산': 'C2-RAT-L-006',
    '서로 같은 함수': 'C2-FUNC-L-051',
    '조건의 부정과 진리집합': 'C2-PROP-L-007',
    '부분집합의 개수': 'C2-SET-L-035',
    '무리함수의 그래프(평행이동, 일반적인 성질)': 'C2-RAD-L-034',
    '합성함수 구하기(값, 식)': 'C2-COMP-L-020',
    '유리함수의 그래프(평행이동, 일반적인 성질)': 'C2-RAT-L-020',
    '무리함수의 최대, 최소': 'C2-RAD-L-066',
    '역함수 구하기(단순계산)': 'C2-INV-L-008',
    'p 이면 q 이다 꼴의 명제': 'C2-PROP-L-036',
    '함수의 개수': 'C2-FUNC-L-095',
    '필요조건과 충분조건': 'C2-PROP-L-066',
    '산술평균과 기하평균': 'C2-PROP-L-096',
    '합집합의 원소의 개수(두 집합)': 'C2-SET-L-097',
}


def verified(folder, hashes, filename):
    data = (folder/filename).read_bytes()
    if hashlib.sha256(data).hexdigest() != hashes.get(filename):
        raise ValueError('MATERIAL_MISSING')
    return data


class StudyBank:
    def __init__(self, raw):
        self.header = None
        self.links = {}
        self.prototype = None
        fingerprint = hashlib.sha256(raw).hexdigest()
        for path in sorted(maker.PACKAGES.glob('*/package.json')):
            folder = path.parent
            hashes = maker.read_json(path)['hashes']
            if hashes.get('template.hwpx') != fingerprint:
                continue
            header = verified(folder, hashes, 'box_header.xml')
            if self.header is not None and header != self.header:
                continue
            self.header = header
            selection = json.loads(verified(folder, hashes, 'selection.json').decode('utf-8-sig'))
            for number, item in selection.items():
                if not number.isdecimal():
                    continue
                if not all(f'{k}_{number}.xml' in hashes for k in ('concept','example')):
                    continue
                ref = folder, hashes, number
                if self.prototype is None:
                    self.prototype = ref
                # Explicit, verified package links override the reviewed example index.
                path_key = item.get('type_path')
                if isinstance(path_key, list) and len(path_key)==4 and all(isinstance(x,str) for x in path_key):
                    self.links.setdefault(tuple(path_key),ref)
                example_id = item.get('example_id')
                if example_id in EXAMPLES.values():
                    self.links.setdefault(example_id,ref)
                if any('용어의 뜻을 간결하고 명확하게' in t for t in item.get('concept_text',[])):
                    self.links.setdefault('definition',ref)
        if not self.prototype:
            raise ValueError('MATERIAL_MISSING')

    def boxes(self, path):
        ref = self.links.get(tuple(path))
        if not ref and len(path)==4 and path[0]=='공통수학2':
            key = 'definition' if path[3]=='정의, 증명, 정리' else EXAMPLES.get(path[3])
            ref = self.links.get(key)
        folder, hashes, number = ref or self.prototype
        for kind in ('concept','example'):
            root = ET.fromstring(verified(folder, hashes, f'{kind}_{number}.xml'))
            box = study_box(root)
            if not ref:
                # Keep just the styled heading, never another exercise or its answer.
                cell = box.find('.//'+P+'tc/'+P+'subList')
                heading = cell[0]
                for child in list(cell):
                    cell.remove(child)
                for child in list(heading):
                    heading.remove(child)
                cell.append(heading)
                run = ET.SubElement(heading,P+'run',charPrIDRef='0')
                label = '관련 개념' if kind=='concept' else '쉬운 예제'
                hint = ' · '+path[-1] if path and kind=='concept' else ''
                ET.SubElement(run,P+'t').text = '◆ '+label+hint
                box.find('.//'+P+'tbl/'+P+'sz').set('height','10500')
                box.find('.//'+P+'cellSz').set('height','10500')
            yield box
