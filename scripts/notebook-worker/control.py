"""Windows operator window; each connection is scoped to a class by the server."""
import json, os, subprocess, sys, tkinter as tk, uuid
from pathlib import Path
from tkinter import ttk, messagebox, filedialog
import base64
from worker import protect, checked_url, checked_token

def main():
    root=tk.Tk();root.title('김수학 오답노트 제작 PC');root.geometry('680x420')
    store=Path(os.environ.get('LOCALAPPDATA',Path.home()))/'KimMathNotebookWorker';store.mkdir(parents=True,exist_ok=True)
    processes={}
    url=tk.StringVar(value='https://www.suhui-secretary.site');name=tk.StringVar();token=tk.StringVar();materials=tk.StringVar();status=tk.StringVar(value='사이트에서 발급한 반별 PC 등록 키를 연결하세요.')
    settings=store/'settings.json'
    if settings.exists():materials.set(json.loads(settings.read_text(encoding='utf8')).get('materials',''))
    setup=ttk.Frame(root)
    def toggle_setup():
        if setup.winfo_manager():setup.pack_forget()
        else:setup.pack(fill='x',before=footer)
    ttk.Button(root,text='연결·자료 설정',command=toggle_setup).pack(pady=8)
    for title,var in [('연결 이름 (학교·반)',name),('김수학 주소',url),('PC 등록 키',token)]:
        ttk.Label(setup,text=title).pack(anchor='w',padx=15);ttk.Entry(setup,textvariable=var,width=85,show='*' if var is token else '').pack(padx=15,pady=3)
    def add():
        try:
            if not name.get().strip() or not token.get().strip():raise ValueError('이름과 등록 키를 입력하세요.')
            cfg={'server':checked_url(url.get().strip()),'name':name.get().strip(),'protected_token':base64.b64encode(protect(checked_token(token.get()).encode())).decode()}
            (store/(uuid.uuid4().hex+'.credentials.json')).write_text(json.dumps(cfg,ensure_ascii=False),encoding='utf8');token.set('');status.set('연결을 저장했습니다. 제작 대기를 시작하세요.')
        except Exception as e:messagebox.showerror('연결 오류',str(e))
    ttk.Button(setup,text='반별 연결 추가',command=add).pack(pady=6)
    def choose():
        selected=filedialog.askdirectory(title='시험별 자료 폴더들이 있는 상위 폴더')
        if selected:materials.set(selected);settings.write_text(json.dumps({'materials':selected}),encoding='utf8')
    ttk.Button(setup,text='개념·예제 자료 폴더 선택',command=choose).pack();ttk.Label(setup,textvariable=materials,wraplength=640).pack()
    def start():
        if not Path(materials.get()).is_dir() or not materials.get():messagebox.showerror('자료 필요','자료 폴더를 선택하세요.');return
        for path in store.glob('*.credentials.json'):
            if path in processes and processes[path].poll() is None:continue
            env=dict(os.environ,NOTEBOOK_PACKAGES_DIR=materials.get(),PYTHONIOENCODING='utf-8')
            processes[path]=subprocess.Popen([sys.executable,str(Path(__file__).with_name('worker.py')),'--config',str(path)],env=env,creationflags=subprocess.CREATE_NO_WINDOW,stdout=subprocess.DEVNULL,stderr=subprocess.DEVNULL)
        status.set(f'{len(processes)}개 반 연결의 제작 대기를 시작했습니다. 이 창을 열어두세요.')
    def stop():
        for p in processes.values():
            if p.poll() is None:p.terminate()
        processes.clear();status.set('대기를 중지했습니다. 진행 중 작업은 점유 만료 후 재시도됩니다.')
    footer=ttk.Frame(root);footer.pack(fill='x')
    ttk.Button(footer,text='자동 제작 대기 시작',command=start).pack(pady=5);ttk.Button(footer,text='중지',command=stop).pack();ttk.Label(footer,textvariable=status,wraplength=640).pack(pady=10)
    def monitor():
        failed=sum(p.poll() is not None for p in processes.values())
        if failed:status.set(f'{failed}개 연결이 중지되었습니다. 사이트에서 PC 권한을 확인하세요.')
        root.after(2000,monitor)
    def close():stop();root.destroy()
    root.protocol('WM_DELETE_WINDOW',close)
    ready=bool(list(store.glob('*.credentials.json'))) and bool(materials.get()) and Path(materials.get()).is_dir()
    if ready:root.after(100,start)
    else:setup.pack(fill='x',before=footer)
    monitor();root.mainloop()
if __name__=='__main__':main()
