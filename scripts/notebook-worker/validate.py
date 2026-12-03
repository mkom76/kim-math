from pathlib import Path
import zipfile,json,xml.etree.ElementTree as E
import sys
W=Path(sys.argv[1]);O=Path(sys.argv[2]);config=json.loads((W/'package.json').read_text(encoding='utf8'))
P='{http://www.hancom.co.kr/hwpml/2011/paragraph}';H='{http://www.hancom.co.kr/hwpml/2011/head}'
students=json.loads((W/'students.json').read_text(encoding='utf8'))
with zipfile.ZipFile(W/'exam.hwpx') as z: src=E.fromstring(z.read('Contents/section0.xml'))
ens={int(x.get('number')):x for x in src.iter(P+'endNote')}
def signature(x):return [(v.tag.split('}')[-1],v.text or '') for v in x.iter() if v.tag in [P+'t',P+'script']]
res=[]
for name,nums in students.items():
 f=O/f"{config['filename_prefix']}_{name}.hwpx"
 with zipfile.ZipFile(f) as z:
  assert z.testzip() is None
  roots=[E.fromstring(z.read(n)) for n in z.namelist() if n.endswith('.xml')]
  sec=E.fromstring(z.read('Contents/section0.xml'));head=E.fromstring(z.read('Contents/header.xml'));ref=head.find(H+'refList')
  for a,g in {'charPrIDRef':'charProperties','paraPrIDRef':'paraProperties','borderFillIDRef':'borderFills','styleIDRef':'styles'}.items():
   ids={v.get('id') for v in ref.find(H+g)}|{'4294967295'}
   for root in roots:
    for x in root.iter():
     if a in x.attrib:assert x.get(a) in ids,(name,a,x.get(a))
  notes=list(sec.iter(P+'endNote'));assert len(notes)==len(nums)
  for j,(note,num) in enumerate(zip(notes,nums),1):
   assert note.get('number')==str(j)
   assert signature(note)==signature(ens[num]),(name,num,'endnote difference')
  assert sec[1].find('.//'+P+'endNote') is not None
  texts=[x.text or '' for x in sec[1].iter(P+'t')];assert json.loads((W/'display_names.json').read_text(encoding='utf8')).get(name,name) in texts
  assert any(config['title'].replace('회차','회') in t.replace('회차','회') for t in texts)
  assert sum(p.get('columnBreak')=='1' for p in sec)==len(nums)
  assert sum(p.get('pageBreak')=='1' for p in sec)==len(nums)-1
  cp=next(x for x in ref.find(H+'charProperties') if x.get('id')=='11')
  assert cp.get('height')=='1000' and cp.find(H+'bold') is not None
  fr=cp.find(H+'fontRef');ff=next(x for x in ref.find(H+'fontfaces') if x.get('lang')=='HANGUL');font=next(x for x in ff if x.get('id')==fr.get('hangul'));assert font.get('face')=='나눔고딕',font.attrib
  res.append({'student':name,'questions':len(nums),'native_equations':len(list(sec.iter(P+'equation'))),'endnotes_preserved':True})
report=json.loads((O/'제작기록.json').read_text(encoding='utf8'));report['validation']=res;report['visual_review']='XML structure checked; native visual review pending';(O/'제작기록.json').write_text(json.dumps(report,ensure_ascii=False,indent=2),encoding='utf8')
print(json.dumps(res,ensure_ascii=False))
