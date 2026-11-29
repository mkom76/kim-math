"""One approved workbook check. Ciphertext transport only; no production DB access."""
import base64
import hashlib
import hmac
import json
import lzma
import os
from pathlib import Path
import re
import secrets
import shutil
import subprocess
import time
import urllib.error
import urllib.request

TASK = '895bb7aa-27cf-4cd4-8eb0-c25c7bdf5406'
SHA = '7a9fbfec3ae9068d34d8f8b7e1dbd071eade9cf5'
PDF_SHA = 'f0d1d5b7ab105cdab1d5be1c7a204fcfcea48e3b9ee26d9caa9c64018063d40c'
PAYLOAD_SHA = 'ac45edaa7a2e1528828e357a968ac04a55b58a132ca3df094b23163a72d88bbd'
ROOT = Path('/home/suhui/kim-math')
WORK = Path('/home/suhui/.cache/kim-math-pdf-live') / TASK
PARTS = 14

def run(args, data=None):
    p = subprocess.run(args, input=data, capture_output=True, cwd=ROOT, timeout=60)
    if p.returncode:raise RuntimeError('Local validation command failed')
    return p.stdout

def emit(name,value):print(name+'='+str(value),flush=True)

def guard():
    if run(['git','rev-parse','HEAD']).decode().strip()!=SHA:raise RuntimeError('Server revision changed')
    for container in ('kim-math-backend','kim-math-mysql'):
        if run(['docker','inspect','--format','{{.State.Health.Status}}',container]).decode().strip()!='healthy':
            raise RuntimeError('Production container is not healthy')

def private_file(path,data):
    fd=os.open(path,os.O_WRONLY|os.O_CREAT|os.O_EXCL,0o600)
    with os.fdopen(fd,'wb') as f:f.write(data)

def validate_packet(p):
    if p.get('task')!=TASK or p.get('phase') not in ('setup','stage','run','cleanup'):raise RuntimeError('Unexpected validation task')
    if p['phase']=='stage' and (type(p.get('index')) is not int or not 0<=p['index']<PARTS):raise RuntimeError('Invalid part index')

def setup():
    WORK.parent.mkdir(parents=True,exist_ok=True,mode=0o700)
    if WORK.parent.is_symlink() or WORK.parent.resolve()!=WORK.parent:raise RuntimeError('Unexpected private parent')
    WORK.mkdir(mode=0o700)
    private_file(WORK/'task',TASK.encode())
    run(['openssl','genpkey','-algorithm','RSA','-pkeyopt','rsa_keygen_bits:2048','-out',str(WORK/'private.pem')])
    os.chmod(WORK/'private.pem',0o600)
    public=run(['openssl','pkey','-in',str(WORK/'private.pem'),'-pubout'])
    emit('public_key_base64',base64.b64encode(public).decode())

def work_guard():
    if WORK.is_symlink() or WORK.resolve()!=WORK or (WORK/'task').read_text()!=TASK:raise RuntimeError('Unexpected private work directory')

def stage(p):
    work_guard()
    data=base64.b64decode(p['blob'],validate=True)
    if not 0<len(data)<=43000:raise RuntimeError('Invalid encrypted part size')
    target=WORK/f"part-{p['index']:02d}"
    if target.exists():
        if target.read_bytes()!=data:raise RuntimeError('Part differs from previous transfer')
    else:private_file(target,data)
    emit('staged_part',p['index'])

class NoRedirect(urllib.request.HTTPRedirectHandler):
    def redirect_request(self,*args,**kwargs):return None

def request_api(path,body,key):
    data=json.dumps(body,ensure_ascii=False,separators=(',',':')).encode()
    request=urllib.request.Request('https://api.openai.com/v1/responses'+path,data=data,
        headers={'Authorization':'Bearer '+key,'Content-Type':'application/json'},method='POST')
    try:
        with urllib.request.build_opener(NoRedirect).open(request,timeout=150) as response:
            raw=response.read(2*1024*1024+1)
            if len(raw)>2*1024*1024:raise RuntimeError('Response exceeds application limit')
            return json.loads(raw)
    except urllib.error.HTTPError as e:
        raise RuntimeError('OpenAI HTTP '+str(e.code)) from None

def encrypt_result(result,key,auth):
    plain=lzma.compress(json.dumps(result,ensure_ascii=False,separators=(',',':')).encode())
    iv=secrets.token_bytes(16)
    cipher=run(['openssl','enc','-aes-256-cbc','-K',key.hex(),'-iv',iv.hex()],plain)
    envelope={'iv':base64.b64encode(iv).decode(),'cipher':base64.b64encode(cipher).decode(),
              'mac':hmac.new(auth,iv+cipher,hashlib.sha256).hexdigest()}
    encoded=base64.b64encode(json.dumps(envelope,separators=(',',':')).encode()).decode()
    private_file(WORK/'result.encrypted',encoded.encode())
    for i in range(0,len(encoded),40000):emit(f'result_part_{i//40000:02d}',encoded[i:i+40000])

def analyze(p):
    work_guard();private_file(WORK/'started',b'No automatic replay')
    wrapped=base64.b64decode(p['wrapped'],validate=True)
    secret=run(['openssl','pkeyutl','-decrypt','-inkey',str(WORK/'private.pem'),'-pkeyopt','rsa_padding_mode:oaep',
                '-pkeyopt','rsa_oaep_md:sha256'],wrapped)
    if len(secret)!=80:raise RuntimeError('Invalid transport secret')
    key,auth,iv=secret[:32],secret[32:64],secret[64:]
    cipher=b''.join((WORK/f'part-{i:02d}').read_bytes() for i in range(PARTS))
    if not hmac.compare_digest(hmac.new(auth,iv+cipher,hashlib.sha256).hexdigest(),p['mac']):raise RuntimeError('Transport authentication failed')
    compressed=run(['openssl','enc','-d','-aes-256-cbc','-K',key.hex(),'-iv',iv.hex()],cipher)
    decoder=lzma.LZMADecompressor(memlimit=32*1024*1024);raw=decoder.decompress(compressed,max_length=4*1024*1024)
    if not decoder.eof or hashlib.sha256(raw).hexdigest()!=PAYLOAD_SHA:raise RuntimeError('Validation payload differs from captured Java requests')
    payload=json.loads(raw)
    if payload['pdfSha256']!=PDF_SHA or payload['subjectId']!='MATH-LOW' or len(payload['requests'])!=7:raise RuntimeError('Unexpected workbook')
    values=json.loads(run(['docker','inspect','--format','{{json .Config.Env}}','kim-math-backend']))
    env=dict(v.split('=',1) for v in values if '=' in v)
    if env.get('HOMEWORK_PDF_MODEL')!='gpt-6.1-sol' or not env.get('OPENAI_API_KEY'):raise RuntimeError('Unexpected AI runtime configuration')
    api_key=env['OPENAI_API_KEY'];result={'batches':payload['batches'],'responses':[],'counts':[],'error':None}
    try:
        bodies=[item['body'] for item in payload['requests']]
        for body in bodies:
            if body['model']!='gpt-6.1-sol' or body['store'] is not False or body['max_output_tokens']!=24000:raise RuntimeError('Unexpected inference bounds')
            counted=request_api('/input_tokens',{k:body[k] for k in ('model','input','instructions','text')},api_key)
            count=counted.get('input_tokens')
            if type(count)!=int or not 0<count<=100000:raise RuntimeError('Token count exceeds bounded test')
            result['counts'].append(count)
        worst=(sum(result['counts'])*2.5+7*24000*10)*1.1/1000000
        if worst>4:raise RuntimeError('Test exceeds USD 4 conservative standard-price bound')
        emit('max_cost_usd',round(worst,6))
        for i,body in enumerate(bodies):
            guard();body['service_tier']='default'
            response=request_api('',body,api_key)
            result['responses'].append(response)
            emit('completed_batch',i+1)
            if response.get('status')!='completed':raise RuntimeError('Incomplete AI response')
    except Exception as e:
        result['error']=str(e) if isinstance(e,RuntimeError) else type(e).__name__
    finally:
        encrypt_result(result,key,auth)
    emit('validation_state','completed' if result['error'] is None else 'failed_no_retry')

def main():
    p=json.loads(base64.b64decode(os.environ['LIVE_PACKET_B64'],validate=True));validate_packet(p)
    if p['phase']!='cleanup':guard()
    if p['phase']=='setup':setup()
    elif p['phase']=='stage':stage(p)
    elif p['phase']=='run':analyze(p)
    else:
        work_guard();shutil.rmtree(WORK);emit('private_validation_cleanup','passed')

if __name__=='__main__':main()
