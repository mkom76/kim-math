"""Outbound-only worker. No server-supplied commands or filesystem paths are executed."""
import argparse, base64, ctypes, getpass, hashlib, json, os, tempfile, threading, time, urllib.request, urllib.error, urllib.parse, zipfile
from pathlib import Path
from maker import BASE, read_json, run
import maker
import pdf_notebook

class NoRedirect(urllib.request.HTTPRedirectHandler):
    def redirect_request(self,*args,**kwargs): raise ValueError('서버 리디렉션은 허용하지 않습니다.')

def protect(data, decrypt=False):
    if os.name!='nt': raise RuntimeError('Windows 사용자 보호 저장소가 필요합니다.')
    from ctypes import wintypes
    class Blob(ctypes.Structure): _fields_=[('size',wintypes.DWORD),('data',ctypes.POINTER(ctypes.c_char))]
    buffer=ctypes.create_string_buffer(data); src=Blob(len(data),ctypes.cast(buffer,ctypes.POINTER(ctypes.c_char))); dst=Blob()
    fn=ctypes.windll.crypt32.CryptUnprotectData if decrypt else ctypes.windll.crypt32.CryptProtectData
    if not fn(ctypes.byref(src),None,None,None,None,1,ctypes.byref(dst)): raise ctypes.WinError()
    try:return ctypes.string_at(dst.data,dst.size)
    finally:ctypes.windll.kernel32.LocalFree(dst.data)

def checked_token(value):
    import re
    value=value.strip()
    if not re.fullmatch(r'[a-f0-9]{8}(?:-[a-f0-9]{4}){3}-[a-f0-9]{12}\.[A-Za-z0-9_-]{43}', value):
        raise ValueError('등록 키가 올바르지 않습니다. 사이트의 등록 키 복사 버튼으로 다시 복사하세요.')
    return value

def checked_url(url, allow_local=False):
    u=urllib.parse.urlsplit(url)
    if u.username or u.password or u.query or u.fragment or not u.hostname: raise ValueError('서버 주소 오류')
    if u.scheme!='https' and not(allow_local and u.scheme=='http' and u.hostname in ('127.0.0.1','localhost')):
        raise ValueError('HTTPS 서버 주소가 필요합니다.')
    return url.rstrip('/')

class Client:
    def __init__(self, url, token, allow_local=False):
        self.url=checked_url(url,allow_local)+'/api/print-worker';self.token=token
        self.opener=urllib.request.build_opener(NoRedirect())
    def call(self,path,data=None,lease=None,binary=False):
        body=data if binary else json.dumps(data,ensure_ascii=False,separators=(',',':')).encode('utf8')
        headers={'Authorization':'Bearer '+self.token,'Content-Type':'application/zip' if binary else 'application/json'}
        if path=='/claim' and pdf_notebook.template():headers['X-Notebook-Pdf']='2'
        if lease:headers['X-Lease-Token']=lease
        if binary:headers['X-Content-SHA256']=hashlib.sha256(body).hexdigest()
        request=urllib.request.Request(self.url+path,body,headers,method='PUT' if binary else 'POST')
        with self.opener.open(request,timeout=60) as r:
            raw=r.read(10*1024*1024+1)
            if len(raw)>10*1024*1024:raise ValueError('서버 응답 용량 초과')
            return json.loads(raw) if raw else None

def catalog():
    result=[]
    for p in sorted(maker.PACKAGES.glob('*/package.json')):
        c=read_json(p)
        if c['id']!=p.parent.name:raise ValueError('자료 ID와 폴더명이 다릅니다.')
        for n,h in c['hashes'].items():
            if Path(n).name!=n or hashlib.sha256((p.parent/n).read_bytes()).hexdigest()!=h:raise ValueError('자료 검증 실패')
        result.append({'id':c['id'],'version':hashlib.sha256(p.read_bytes()).hexdigest(),'examId':c['exam_id'],'title':c['title'],'questions':[int(n) for n in c['ranges']]})
    return result

def produce(claim, destination):
    packages={p['id']:p for p in catalog()}
    groups={}
    snapshot=claim['snapshot']
    for student in snapshot['students']:
        pid=student['package_id'];p=packages.get(pid)
        if not p or p['version']!=student['package_version'] or str(p['examId'])!=str(snapshot['exam_id']):raise ValueError('MATERIAL_MISSING')
        groups.setdefault(pid,[]).append(student)
    with zipfile.ZipFile(destination,'w',zipfile.ZIP_DEFLATED) as archive:
        names=set()
        with tempfile.TemporaryDirectory(prefix='print-job-') as tmp:
            for pid,students in groups.items():
                source=Path(tmp)/'snapshot.json';source.write_text(json.dumps({'schema_version':1,'exam_id':snapshot['exam_id'],'students':students},ensure_ascii=False),encoding='utf8')
                output=run(source,pid,Path(tmp)/'results')
                for file in (output/'student-files').glob('*.hwpx'):
                    if file.name.casefold() in names:raise ValueError('중복 파일명')
                    names.add(file.name.casefold());archive.write(file,file.name)
            if len(names)!=len(snapshot['students']):raise ValueError('학생 파일 수 불일치')
    with zipfile.ZipFile(destination) as z:
        if z.testzip() is not None:raise ValueError('VALIDATION_FAILED')

def process(client, claim):
    jid=claim['id'];lease=claim['leaseToken']
    import re
    if not re.fullmatch('[a-f0-9-]{36}',jid) or not re.fullmatch('[a-f0-9-]{36}',lease):raise ValueError('작업 식별자 오류')
    stop=threading.Event();lost=threading.Event()
    def heartbeat():
        while not stop.wait(30):
            try:client.call('/'+jid+'/heartbeat',lease=lease)
            except Exception:lost.set();return
    thread=threading.Thread(target=heartbeat,daemon=True);thread.start()
    try:
        with tempfile.TemporaryDirectory(prefix='notebook-upload-') as tmp:
            artifact=Path(tmp)/'notebooks.zip'
            try:
                if claim['snapshot'].get('schema_version')==2:pdf_notebook.produce(client,claim,artifact)
                else:produce(claim,artifact)
            except Exception as e:
                code=str(e) if str(e) in ('MATERIAL_MISSING','VALIDATION_FAILED') else 'BUILD_FAILED'
                if not lost.is_set():client.call('/'+jid+'/fail',{'code':code},lease)
                return
            if lost.is_set():return
            data=artifact.read_bytes()
            if len(data)>50*1024*1024:client.call('/'+jid+'/fail',{'code':'VALIDATION_FAILED'},lease);return
            for attempt in range(3):
                try:client.call('/'+jid+'/artifact',data,lease,True);return
                except urllib.error.HTTPError as e:
                    if e.code<500:raise
                except (TimeoutError,urllib.error.URLError):pass
                if attempt<2:time.sleep(2)
    finally:stop.set();thread.join(timeout=65)

def main():
    ap=argparse.ArgumentParser();ap.add_argument('--config',type=Path,required=True);ap.add_argument('--register',action='store_true');ap.add_argument('--server');ap.add_argument('--once',action='store_true');ap.add_argument('--allow-local-test',action='store_true');args=ap.parse_args()
    if args.register:
        url=checked_url(args.server or '',args.allow_local_test)
        token=getpass.getpass('사이트에서 발급한 PC 등록 키: ')
        args.config.parent.mkdir(parents=True,exist_ok=True)
        with args.config.open('x',encoding='utf8') as f:json.dump({'server':url,'protected_token':base64.b64encode(protect(token.encode())).decode()},f)
        print('이 Windows 사용자 계정에 등록 키를 보호 저장했습니다.');return
    cfg=read_json(args.config);client=Client(cfg['server'],protect(base64.b64decode(cfg['protected_token']),True).decode(),args.allow_local_test)
    while True:
        try:
            client.call('/catalog',catalog());job=client.call('/claim')
            if job:process(client,job)
        except urllib.error.HTTPError as e:
            print('서버 요청 실패:',e.code,flush=True)
            if e.code in (401,403):raise SystemExit('PC 연결 권한을 다시 확인하세요.')
        except Exception as e:print('작업 대기 중 오류:',type(e).__name__,flush=True)
        if args.once:return
        time.sleep(15)
if __name__=='__main__':main()
