#!/usr/bin/env bash
# Owner-dispatched deployment setup. No student data, SQL, paid calls, or secret output.
set -euo pipefail
cd /home/suhui/kim-math
python3 - <<'PY'
import base64, hashlib, io, json, os, pathlib, re, stat, subprocess, tempfile, time, uuid, zipfile
ROOT = pathlib.Path('/home/suhui/kim-math')
REFS = ROOT / 'notebook-reference-data'
PINS = [
    ('dd07_p001_eq01.png', 'abfe862ae8d05db877fc576f84bbb4cd2e80c841fc8b948d05835029fc0df16e'),
    ('dd07_p005_ann01.png', '8111e655ca71ed45d386d63259c394b6f8ca4436614f525c8eaa52496bd1129e'),
]
STYLE_PINS = [
    ('suhui-style-v2-line.png', '2d48128e38139e2d842407a5a4cc10082c0e7d4c377569bba7dcdf805c1984ad'),
    ('suhui-style-v2-proof.png', '3e847e27a27e47c318a56d9f6b96d7bc2f4ee6b5988f0b44f4d0ae92c8b605fd'),
    ('suhui-style-v2-words.png', '05fe1c253d92ad90438cb254c5437d471c6860e93ff1964f583773ad258785e7'),
]
def decode_style_bundle(payload, pins):
    if not payload or len(payload) > 196608: raise RuntimeError('Invalid style bundle size')
    data = base64.b64decode(payload, validate=True)
    if len(data) > 160000: raise RuntimeError('Style bundle too large')
    decoded = {}
    with zipfile.ZipFile(io.BytesIO(data)) as bundle:
        if len(bundle.infolist()) != len(pins) or set(bundle.namelist()) != {name for name,_ in pins}:
            raise RuntimeError('Unexpected style bundle entries')
        for name,digest in pins:
            info = bundle.getinfo(name)
            if info.file_size > 4*1024*1024 or stat.S_IFMT(info.external_attr >> 16) == stat.S_IFLNK:
                raise RuntimeError('Invalid private style entry')
            pixels = bundle.read(name)
            if hashlib.sha256(pixels).hexdigest() != digest: raise RuntimeError('Private style checksum mismatch')
            decoded[name] = pixels
    return decoded

def style_transfer_directory(root, expected, create=False):
    if not re.fullmatch('[a-f0-9]{40}', expected): raise RuntimeError('Invalid transfer revision')
    directory = root / '.notebook-style-transfer'
    if directory.is_symlink() or directory.resolve().parent != root.resolve():
        raise RuntimeError('Unexpected transfer directory')
    if create: directory.mkdir(mode=0o700, exist_ok=True)
    if not directory.is_dir(): raise RuntimeError('Missing transfer directory')
    if os.name != 'nt' and stat.S_IMODE(directory.stat().st_mode) & 0o077:
        raise RuntimeError('Transfer directory is not private')
    allowed = {'revision', 'part-a', 'part-b'}
    if any(p.name not in allowed or p.is_symlink() or not p.is_file() for p in directory.iterdir()):
        raise RuntimeError('Unexpected transfer entry')
    revision = directory / 'revision'
    if revision.exists():
        if revision.stat().st_size != 40 or revision.read_text() != expected: raise RuntimeError('Transfer revision mismatch')
    elif create: atomic(revision, expected.encode(), 0o600)
    else: raise RuntimeError('Missing transfer revision')
    return directory

def stage_style_transfer(root, expected, part, payload):
    # Each SSH command carries at most 90 KB, below Linux's per-argument limit.
    if part not in ('a','b') or not payload or len(payload) > 90000 or not re.fullmatch('[A-Za-z0-9+/=]+', payload):
        raise RuntimeError('Invalid transfer part')
    directory = style_transfer_directory(root, expected, create=True)
    path = directory / ('part-' + part)
    if path.exists() and path.read_text() != payload: raise RuntimeError('Transfer part already differs')
    atomic(path, payload.encode('ascii'), 0o600)

def read_style_transfer(root, expected):
    directory = style_transfer_directory(root, expected)
    paths = [directory / ('part-' + part) for part in ('a','b')]
    if any(not p.is_file() or p.stat().st_size > 90000 for p in paths):
        raise RuntimeError('Missing or oversized transfer part')
    return ''.join(p.read_text(encoding='ascii') for p in paths)

def clear_style_transfer(root, expected):
    path = root / '.notebook-style-transfer'
    if not path.exists() and not path.is_symlink(): return
    directory = style_transfer_directory(root, expected)
    for name in ('part-a', 'part-b', 'revision'):
        (directory / name).unlink(missing_ok=True)
    directory.rmdir()

COMPOSE = ['docker-compose', '-f', str(ROOT / 'docker-compose.prod.yml')]
def run(args):
    return subprocess.run(args, cwd=ROOT, check=True, text=True, capture_output=True).stdout.strip()
def inspect(template):
    return run(['docker','inspect','--format',template,'kim-math-backend'])
def atomic(path, data, mode):
    fd, name = tempfile.mkstemp(prefix='.notebook-', dir=path.parent)
    try:
        with os.fdopen(fd,'wb') as f:
            f.write(data); f.flush(); os.fsync(f.fileno())
        os.chmod(name, mode)
        os.replace(name, path)
    finally:
        if os.path.exists(name): os.unlink(name)
def settings(values):
    path = ROOT / '.env'
    lines = path.read_text().splitlines()
    for key, value in values.items():
        lines = [line for line in lines if not re.match(r'^\s*(?:export\s+)?'+re.escape(key)+r'\s*=',line)]
        if '\n' in value or '\r' in value: raise RuntimeError('Invalid environment value')
        lines.append(key+'='+value)
    atomic(path, ('\n'.join(lines)+'\n').encode(), stat.S_IMODE(path.stat().st_mode))
def verify_files(pins=PINS):
    for name, digest in pins:
        if (REFS/name).is_symlink() or hashlib.sha256((REFS/name).read_bytes()).hexdigest() != digest:
            raise RuntimeError('Private reference checksum mismatch')
def wait_healthy():
    for _ in range(40):
        if inspect('{{.State.Health.Status}}') == 'healthy': return
        time.sleep(3)
    raise RuntimeError('Backend did not become healthy')
def render_mode_pins(mode):
    if mode == 'code-handwriting': return [] # Teacher ink is bundled with the frontend.
    if mode == 'server-image': return STYLE_PINS
    if mode == 'client-handwriting': return PINS
    raise RuntimeError('Unknown notebook rendering mode')

def verify_ready(expected):
    if inspect('{{index .Config.Labels "org.opencontainers.image.revision"}}') != expected:
        raise RuntimeError('Unexpected backend image revision')
    values = json.loads(run(['docker','inspect','--format','{{json .Config.Env}}','kim-math-backend']))
    env = dict(value.split('=',1) for value in values if '=' in value)
    required = {'SOLUTION_NOTEBOOK_ENABLED':'true','SOLUTION_NOTEBOOK_DAILY_LIMIT':'3',
                'SOLUTION_NOTEBOOK_GLOBAL_DAILY_LIMIT':'20','SOLUTION_NOTEBOOK_GLOBAL_MONTHLY_LIMIT':'200',
                'SOLUTION_NOTEBOOK_REFERENCE_DIR':'/run/notebook-references',
                'SOLUTION_NOTEBOOK_USAGE_DIR':'/var/lib/kim-math/notebook-usage','SPRING_PROFILES_ACTIVE':'prod'}
    if any(env.get(k) != v for k,v in required.items()) or not env.get('OPENAI_API_KEY'):
        raise RuntimeError('Notebook runtime configuration is not ready')
    mode = env.get('SOLUTION_NOTEBOOK_RENDER_MODE','client-handwriting')
    active_pins = render_mode_pins(mode)
    verify_files(active_pins)
    for name,digest in active_pins:
        actual = run(['docker','exec','kim-math-backend','sha256sum','/run/notebook-references/'+name]).split()[0]
        if actual != digest: raise RuntimeError('Container reference checksum mismatch')
    run(['docker','exec','kim-math-backend','sh','-c','test -w /var/lib/kim-math/notebook-usage'])
    print('notebook_enabled=true')
    print('student_daily_limit=3')
    print('site_daily_limit=20')
    print('site_monthly_limit=200')
    print('private_references_verified='+str(len(active_pins)))
    print('notebook_render_mode='+mode)
    print('openai_key_configured=true')

def switch_render_mode(expected, target):
    if inspect('{{index .Config.Labels "org.opencontainers.image.revision"}}') != expected:
        raise RuntimeError('Expected code has not been deployed')
    values = json.loads(run(['docker','inspect','--format','{{json .Config.Env}}','kim-math-backend']))
    env = dict(value.split('=',1) for value in values if '=' in value)
    previous = env.get('SOLUTION_NOTEBOOK_RENDER_MODE','client-handwriting')
    render_mode_pins(previous)
    verify_files(render_mode_pins(target))
    settings({'SOLUTION_NOTEBOOK_RENDER_MODE':target})
    try:
        run(COMPOSE+['up','-d','--no-deps','backend'])
        wait_healthy()
        verify_ready(expected)
        print('notebook_render_mode_operation=passed')
    except Exception:
        settings({'SOLUTION_NOTEBOOK_RENDER_MODE':previous})
        run(COMPOSE+['up','-d','--no-deps','backend'])
        wait_healthy()
        verify_ready(expected)
        print('notebook_render_mode_operation=failed_previous_mode_restored')
        raise
operation = os.environ.get('NOTEBOOK_OPERATION','')
expected = os.environ.get('NOTEBOOK_EXPECTED_SERVER_SHA','')
if not re.fullmatch('[a-f0-9]{40}', expected): raise RuntimeError('Invalid expected server revision')
if run(['git','rev-parse','HEAD']) != expected: raise RuntimeError('Production revision changed')
if run(['git','status','--porcelain','--untracked-files=no']): raise RuntimeError('Production has tracked edits')
if operation == 'notebook-style-stage':
    part = os.environ.get('NOTEBOOK_STYLE_TRANSFER_PART','')
    keys = ('NOTEBOOK_REF1_A','NOTEBOOK_REF1_B') if part == 'a' else ('NOTEBOOK_REF2','NOTEBOOK_REF3')
    stage_style_transfer(ROOT, expected, part, ''.join(os.environ.get(key,'') for key in keys))
    print('notebook_style_transfer_part='+part)
elif operation == 'notebook-style-cleanup':
    clear_style_transfer(ROOT, expected)
    print('notebook_style_transfer_cleanup=passed')
elif operation == 'notebook-style-prepare':
    # Reassemble private chunks on the server, without a large SSH command argument.
    try: decoded = decode_style_bundle(read_style_transfer(ROOT, expected), STYLE_PINS)
    finally: clear_style_transfer(ROOT, expected)
    if REFS.is_symlink() or REFS.resolve().parent != ROOT.resolve():
        raise RuntimeError('Unexpected private reference directory')
    if not REFS.is_dir(): raise RuntimeError('Existing notebook setup is required')
    for name,pixels in decoded.items():
        path = REFS/name
        if path.is_symlink(): raise RuntimeError('Unexpected style reference link')
        if path.exists():
            if path.read_bytes() != pixels: raise RuntimeError('Unexpected existing style reference')
        else: atomic(path,pixels,0o600)
    gid = int(run(['docker','exec','kim-math-backend','id','-g']))
    image = inspect('{{.Image}}')
    if inspect('{{index .Config.Labels "com.docker.compose.project"}}') != 'kim-math':
        raise RuntimeError('Unexpected compose project')
    files = ' '.join('/refs/'+name for name,_ in STYLE_PINS)
    run(['docker','run','--rm','--network','none','--read-only','--user','0',
         '--mount','type=bind,source='+str(REFS)+',target=/refs','--entrypoint','sh',image,'-c',
         'chgrp '+str(gid)+' '+files+' && chmod 440 '+files])
    verify_files(STYLE_PINS)
    print('notebook_style_prepare=passed')
    print('private_style_references_verified=3')
    print('paid_calls=0')
elif operation == 'notebook-prepare':
    # Only the two explicitly approved immutable reference images are accepted.
    payloads = [os.environ.get('NOTEBOOK_REF1_A','')+os.environ.get('NOTEBOOK_REF1_B',''),os.environ.get('NOTEBOOK_REF2','')]
    decoded = [base64.b64decode(v, validate=True) for v in payloads]
    for data, (_, digest) in zip(decoded,PINS):
        if hashlib.sha256(data).hexdigest() != digest: raise RuntimeError('Transfer checksum mismatch')
    REFS.mkdir(mode=0o750, exist_ok=True)
    for data,(name,digest) in zip(decoded,PINS):
        path = REFS/name
        if path.exists():
            if hashlib.sha256(path.read_bytes()).hexdigest() != digest: raise RuntimeError('Unexpected existing reference')
        else: atomic(path,data,0o600)
    uid = int(run(['docker','exec','kim-math-backend','id','-u']))
    gid = int(run(['docker','exec','kim-math-backend','id','-g']))
    project = inspect('{{index .Config.Labels "com.docker.compose.project"}}')
    if project != 'kim-math': raise RuntimeError('Unexpected compose project')
    image = inspect('{{.Image}}')
    volume = 'kim-math_notebook-usage'
    run(['docker','volume','create','--label','com.docker.compose.project=kim-math',
         '--label','com.docker.compose.volume=notebook-usage',volume])
    run(['docker','run','--rm','--network','none','--read-only','--user','0',
         '--mount','type=bind,source='+str(REFS)+',target=/refs',
         '--mount','type=volume,source='+volume+',target=/usage','--entrypoint','sh',image,'-c',
         'chgrp '+str(gid)+' /refs /refs/*.png && chmod 750 /refs && chmod 440 /refs/*.png && chown '+str(uid)+':'+str(gid)+' /usage && chmod 700 /usage'])
    probe = '.notebook-probe-'+uuid.uuid4().hex
    run(['docker','run','--rm','--network','none','--read-only','--user',str(uid)+':'+str(gid),
         '--mount','type=bind,source='+str(REFS)+',target=/refs,readonly',
         '--mount','type=volume,source='+volume+',target=/usage','--entrypoint','sh',image,'-c',
         'test -r /refs/dd07_p001_eq01.png && test -r /refs/dd07_p005_ann01.png && : > "/usage/$1" && rm -- "/usage/$1"','sh',probe])
    # Preserve the resolved existing feedback key; never send it to the workflow runner.
    config = json.loads(run(COMPOSE+['config','--format','json']))
    key = config['services']['backend']['environment'].get('OPENAI_API_KEY','')
    updates = {'SOLUTION_NOTEBOOK_ENABLED':'false','SOLUTION_NOTEBOOK_DAILY_LIMIT':'3',
               'SOLUTION_NOTEBOOK_GLOBAL_DAILY_LIMIT':'20','SOLUTION_NOTEBOOK_GLOBAL_MONTHLY_LIMIT':'200',
               'SOLUTION_NOTEBOOK_REFERENCE_HOST_DIR':str(REFS)}
    if not key:
        key = run(['docker','exec','kim-math-backend','printenv','OPENAI_API_KEY'])
        if not re.fullmatch(r'sk-[A-Za-z0-9_-]+',key): raise RuntimeError('Existing feedback key unavailable')
        updates['OPENAI_API_KEY'] = key
    settings(updates)
    verify_files()
    print('notebook_prepare=passed')
    print('private_references_verified=2')
    print('usage_volume_permissions=passed')
    print('openai_key_reused=true')
elif operation in ('notebook-style-activate','notebook-style-disable','notebook-code-activate'):
    target = {'notebook-style-activate':'server-image','notebook-style-disable':'client-handwriting',
              'notebook-code-activate':'code-handwriting'}[operation]
    switch_render_mode(expected, target)
elif operation == 'notebook-activate':
    if inspect('{{index .Config.Labels "org.opencontainers.image.revision"}}') != expected:
        raise RuntimeError('Expected code has not been deployed')
    verify_files()
    settings({'SOLUTION_NOTEBOOK_ENABLED':'true'})
    try:
        run(COMPOSE+['up','-d','--no-deps','backend'])
        wait_healthy()
        verify_ready(expected)
        print('notebook_activation=passed')
    except Exception:
        # Fail closed once; do not retry image generation or change database state.
        settings({'SOLUTION_NOTEBOOK_ENABLED':'false'})
        run(COMPOSE+['up','-d','--no-deps','backend'])
        print('notebook_activation=failed_feature_disabled')
        raise
elif operation in ('notebook-verify','notebook-style-verify'):
    wait_healthy()
    verify_ready(expected)
    print('notebook_verification=passed')
else:
    raise RuntimeError('Unsupported notebook operation')
PY
