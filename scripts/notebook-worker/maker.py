"""Offline HWPX pipeline. Accepts grading snapshots; never changes grades."""
from pathlib import Path
from decimal import Decimal, InvalidOperation
import argparse, hashlib, json, re, shutil, subprocess, sys, tempfile, uuid, zipfile, os

BASE = Path(__file__).resolve().parent
PACKAGES = Path(os.environ.get('NOTEBOOK_PACKAGES_DIR', BASE/'packages')).resolve()

def read_json(path):
    return json.loads(Path(path).read_text(encoding='utf-8-sig'))

def safe_name(value):
    if not isinstance(value, str) or not value.strip() or len(value) > 100:
        raise ValueError('이름 또는 파일명이 비어 있거나 너무 깁니다.')
    if re.search(r'[<>:"/\\|?*\x00-\x1f]', value) or value.endswith((' ', '.')):
        raise ValueError('이름에 파일명으로 사용할 수 없는 문자가 있습니다.')
    if value.split('.')[0].upper() in {'CON','PRN','AUX','NUL', *[f'{x}{n}' for x in ('COM','LPT') for n in range(1,10)]}:
        raise ValueError('예약된 파일명입니다.')
    return value

def number(value):
    if isinstance(value, bool): raise ValueError('점수 형식 오류')
    try: n = Decimal(str(value))
    except InvalidOperation: raise ValueError('점수 형식 오류') from None
    if not n.is_finite(): raise ValueError('유한한 점수가 필요합니다.')
    return n

def selections(snapshot):
    """Only explicitly graded results; null never means zero."""
    if snapshot.get('schema_version') != 1: raise ValueError('채점 결과 형식 버전이 다릅니다.')
    result, skipped, identities, names = {}, [], set(), set()
    for student in snapshot['students']:
        sid = str(student['student_id'])
        name = safe_name(student['name'])
        name = safe_name(name + '_' + safe_name(sid))
        if sid in identities or name.casefold() in names:
            raise ValueError('학생 ID 또는 이름이 중복됩니다. 동명이인은 구분 이름을 사용하세요.')
        identities.add(sid); names.add(name.casefold())
        status = student['status']
        if status in ('not_submitted', 'absent'):
            skipped.append({'student_id': sid, 'reason': status}); continue
        if status != 'submitted': raise ValueError('알 수 없는 제출 상태')
        wrong, seen = [], set()
        for q in student['questions']:
            n = q['number']
            if type(n) is not int or n < 1 or n in seen: raise ValueError('문항 번호 오류 또는 중복')
            seen.add(n)
            state = q['state']
            if state == 'ungraded':
                skipped.append({'student_id': sid, 'number': n, 'reason': 'ungraded'}); continue
            if state != 'graded' or q.get('score') is None: raise ValueError('채점 상태와 점수가 일치하지 않습니다.')
            score, maximum = number(q['score']), number(q['max_score'])
            if maximum <= 0 or not 0 <= score <= maximum: raise ValueError('배점 또는 점수 범위 오류')
            if score < maximum: wrong.append(n)
        if wrong: result[name] = sorted(wrong)
        else: skipped.append({'student_id': sid, 'reason': 'no_graded_errors'})
    return result, skipped

def verify_package(package, snapshot):
    config = read_json(package/'package.json')
    if str(config['exam_id']) != str(snapshot['exam_id']):
        raise ValueError('시험 ID가 자료와 다릅니다. 다른 시험지를 자동 적용하지 않습니다.')
    safe_name(config['filename_prefix'])
    for name, expected in config['hashes'].items():
        if Path(name).name != name: raise ValueError('잘못된 자료 경로')
        if hashlib.sha256((package/name).read_bytes()).hexdigest() != expected:
            raise ValueError('자료가 변경되었습니다. 개념·예제 연결을 재검토하세요: '+name)
    return config

def run(snapshot_path, package_id, output_root=None):
    if not re.fullmatch('[a-z0-9-]+', package_id): raise ValueError('잘못된 자료 ID')
    snapshot = read_json(snapshot_path)
    package = PACKAGES/package_id
    config = verify_package(package, snapshot)
    selected, skipped = selections(snapshot)
    if not selected: raise ValueError('채점된 오답이 없습니다. 결과 파일은 생성하지 않았습니다.')
    needed = {n for nums in selected.values() for n in nums}
    missing = sorted(n for n in needed if str(n) not in config['ranges'] or
                     any(not (package/f'{kind}_{n}.xml').exists() for kind in ('concept','example')))
    if missing: raise ValueError('문항·개념·예제 준비가 필요합니다: '+','.join(map(str, missing)))
    output_root = Path(output_root or BASE/'results'); output_root.mkdir(parents=True, exist_ok=True)
    job_id = uuid.uuid4().hex
    destination = output_root/job_id
    with tempfile.TemporaryDirectory(prefix='.building-', dir=output_root) as temp:
        stage = Path(temp); work = stage/'package'; out = stage/'student-files'
        shutil.copytree(package, work)
        (work/'students.json').write_text(json.dumps(selected, ensure_ascii=False), encoding='utf-8')
        display_names={safe_name(s['name'])+'_'+safe_name(str(s['student_id'])):s['name'] for s in snapshot['students']}
        (work/'display_names.json').write_text(json.dumps(display_names,ensure_ascii=False),encoding='utf8')
        for script in ('assemble.py','validate.py'):
            completed = subprocess.run([sys.executable, str(BASE/script), str(work), str(out)],
                capture_output=True, encoding='utf-8', errors='replace', timeout=180)
            if completed.returncode:
                raise RuntimeError(f'{script} 제작/검사 실패: '+completed.stderr[-2000:])
        archive = stage/'오답노트.zip'
        files = sorted(out.glob('*.hwpx'))
        if len(files) != len(selected): raise RuntimeError('학생 파일 개수가 일치하지 않습니다.')
        with zipfile.ZipFile(archive, 'w', zipfile.ZIP_DEFLATED) as z:
            for file in files: z.write(file, file.name)
        with zipfile.ZipFile(archive) as z:
            if z.testzip() is not None: raise RuntimeError('ZIP 무결성 검사 실패')
        report = {'job_id': job_id, 'exam_id': snapshot['exam_id'], 'package':package_id,
                  'status':'generated_needs_visual_review', 'students':selected, 'skipped':skipped,
                  'zip_sha256':hashlib.sha256(archive.read_bytes()).hexdigest(),
                  'visual_review':'한글 화면 검수는 자동 실행하지 않았습니다.'}
        (stage/'result.json').write_text(json.dumps(report, ensure_ascii=False, indent=2), encoding='utf-8')
        shutil.rmtree(work)  # only our TemporaryDirectory child, never user input
        stage.rename(destination)
    return destination

def main():
    parser = argparse.ArgumentParser(description='채점 결과 → 학생별 HWPX → ZIP')
    parser.add_argument('results', type=Path)
    parser.add_argument('--package', required=True)
    parser.add_argument('--output', type=Path)
    args = parser.parse_args()
    try: print(run(args.results, args.package, args.output))
    except (ValueError, OSError, KeyError, RuntimeError, subprocess.TimeoutExpired) as e:
        parser.exit(1, str(e)+'\n')

if __name__ == '__main__': main()
