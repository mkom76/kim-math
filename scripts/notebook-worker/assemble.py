from pathlib import Path
import zipfile,xml.etree.ElementTree as E,copy,json,io,re,datetime
import sys
import notebook_layout as layout
W=Path(sys.argv[1]);O=Path(sys.argv[2]);O.mkdir(exist_ok=True,parents=True)
config=json.loads((W/'package.json').read_text(encoding='utf8'))
P='{http://www.hancom.co.kr/hwpml/2011/paragraph}';H='{http://www.hancom.co.kr/hwpml/2011/head}';C='{http://www.hancom.co.kr/hwpml/2011/core}';OP='{http://www.idpf.org/2007/opf/}'
tz=zipfile.ZipFile(W/'template.hwpx');ez=zipfile.ZipFile(W/'exam.hwpx')
parts={n:tz.read(n) for n in tz.namelist()}
for _,ns in E.iterparse(io.BytesIO(parts['Contents/header.xml']),events=['start-ns']):E.register_namespace(*ns)
head=E.parse(W/'box_header.xml').getroot();eh=E.fromstring(ez.read('Contents/header.xml'));ref=head.find(H+'refList');er=eh.find(H+'refList');maps={};fm={}
for ff in er.find(H+'fontfaces'):
 lang=ff.get('lang');dst=next(x for x in ref.find(H+'fontfaces') if x.get('lang')==lang);fm[lang.lower()]={}
 for f in ff:
  nf=copy.deepcopy(f);nid=str(max([int(x.get('id')) for x in dst]+[-1])+1);nf.set('id',nid);dst.append(nf);fm[lang.lower()][f.get('id')]=nid
 dst.set('fontCnt',str(len(dst)))
for group in er:
 tag=group.tag.split('}')[-1]
 if tag=='fontfaces':continue
 dst=ref.find(group.tag)
 if dst is None:dst=E.SubElement(ref,group.tag,dict(group.attrib))
 maps[tag]={};n=max([int(x.get('id','0')) for x in dst]+[-1])+1
 for child in group:maps[tag][child.get('id')]=str(n);n+=1
attrmap={'charPrIDRef':'charProperties','paraPrIDRef':'paraProperties','borderFillIDRef':'borderFills','tabPrIDRef':'tabProperties','styleIDRef':'styles','nextStyleIDRef':'styles','outlineShapeIDRef':'numberings','memoShapeIDRef':'memoProperties'}
def remap(root):
 for x in root.iter():
  for a,g in attrmap.items():
   if a in x.attrib and x.get(a) in maps.get(g,{}):x.set(a,maps[g][x.get(a)])
  if x.tag==H+'fontRef':
   for lang,v in list(x.attrib.items()):x.set(lang,fm[lang][v])
  if x.tag==H+'heading' and x.get('type') in ['NUMBER','OUTLINE'] and x.get('idRef') in maps['numberings']:x.set('idRef',maps['numberings'][x.get('idRef')])
 return root
for group in er:
 tag=group.tag.split('}')[-1]
 if tag=='fontfaces':continue
 dst=ref.find(group.tag)
 for child in group:
  n=remap(copy.deepcopy(child));n.set('id',maps[tag][child.get('id')]);dst.append(n)
 dst.set('itemCnt',str(len(dst)))
manifest=E.fromstring(parts['Contents/content.hpf']);mf=manifest.find(OP+'manifest');em=E.fromstring(ez.read('Contents/content.hpf')).find(OP+'manifest');bm={}
for item in em:
 href=item.get('href','')
 if href.startswith('BinData/'):
  new='exam_'+item.get('id');bm[item.get('id')]=new;nh='BinData/exam_'+Path(href).name;parts[nh]=ez.read(href);ni=copy.deepcopy(item);ni.set('id',new);ni.set('href',nh);mf.append(ni)
sec=E.fromstring(parts['Contents/section0.xml']);es=E.fromstring(ez.read('Contents/section0.xml'))
# Fixed-height empty first-line paragraph styles; template typography retained.
pps=ref.find(H+'paraProperties');blankids={}
for height in [1100,4000,700]:
 pr=copy.deepcopy(next(x for x in pps if x.get('id')=='6'));nid=str(max(int(x.get('id')) for x in pps)+1);pr.set('id',nid)
 for sp in pr.iter(H+'lineSpacing'):sp.set('type','FIXED');sp.set('value',str(height))
 pps.append(pr);blankids[height]=nid
pps.set('itemCnt',str(len(pps)))
def blank(height=1100,page=False,column=False):
 p=E.Element(P+'p',id='0',paraPrIDRef=blankids[height],styleIDRef='0',pageBreak=str(int(page)),columnBreak=str(int(column)),merged='0');r=E.SubElement(p,P+'run',charPrIDRef='0');E.SubElement(r,P+'t');return p

def clear_layout(root):
 for x in root.iter():
  for c in list(x):
   if c.tag==P+'linesegarray':x.remove(c)
 return root
ranges={int(k):tuple(v) for k,v in config['ranges'].items()}
questions={}
for num,(a,b) in ranges.items():
 q=[]
 for op in list(es)[a:b]:
  p=remap(copy.deepcopy(op));clear_layout(p);p.set('pageBreak','0');p.set('columnBreak','0')
  for el in p.iter():
   for att in ['binaryItemIDRef','thumbnailBinIDRef']:
    if el.get(att) in bm:el.set(att,bm[el.get(att)])
  q.append(p)
 questions[num]=q
# Set all source paragraph keep/page properties to allow reflow in new column.
for pr in pps:
 bs=pr.find(H+'breakSetting')
 if bs is not None:bs.set('pageBreakBefore','0')

students=json.loads((W/'students.json').read_text(encoding='utf8'));report=[]
for name,nums in students.items():
 display=json.loads((W/'display_names.json').read_text(encoding='utf8')).get(name,name)
 dst=E.Element(sec.tag,sec.attrib)
 cover,title=layout.front(sec,config['title'],display)
 dst.extend([cover,title])
 for j,num in enumerate(nums,1):
  if j>1:dst.append(blank(1100,page=True))
  q=copy.deepcopy(questions[num])
  if j==1:
   first=q.pop(0)
   for r in list(first):
    if r.tag==P+'run':title.append(r)
   for en in title.iter(P+'endNote'):en.set('number','1')
   for au in title.iter(P+'autoNum'):
    if au.get('numType')=='ENDNOTE':au.set('num','1')
  for p in q:
   for en in p.iter(P+'endNote'):en.set('number',str(j))
   for au in p.iter(P+'autoNum'):
    if au.get('numType')=='ENDNOTE':au.set('num',str(j))
   dst.append(p)
  dst.append(blank(1100,column=True))
  dst.append(layout.analysis(sec))
  for kind in ['concept','example']:
   dst.append(blank(700))
   dst.append(layout.study_box(E.parse(W/f'{kind}_{num}.xml').getroot()))
 layout.unique_ids(dst) # Preserve template solutions section and source endnote content.
 outparts=dict(parts);outparts['Contents/header.xml']=E.tostring(head,encoding='utf-8',xml_declaration=True);outparts['Contents/content.hpf']=E.tostring(manifest,encoding='utf-8',xml_declaration=True);outparts['Contents/section0.xml']=E.tostring(dst,encoding='utf-8',xml_declaration=True)
 outparts.pop('Preview/PrvText.txt',None);outparts.pop('Preview/PrvImage.png',None)
 outparts['BinData/image1.png']=layout.named_cover(parts['BinData/image1.png'],display)
 path=O/f"{config['filename_prefix']}_{name}.hwpx"
 with zipfile.ZipFile(path,'w',zipfile.ZIP_DEFLATED) as oz:
  for n,d in outparts.items():oz.writestr(n,d,compress_type=zipfile.ZIP_STORED if n=='mimetype' else zipfile.ZIP_DEFLATED)
 assert len(list(dst.iter(P+'endNote')))==len(nums)
 report.append({'student':name,'exam_questions':nums,'file':str(path),'endnotes':len(nums)})
(O/'제작기록.json').write_text(json.dumps({'created':datetime.datetime.now().isoformat(),'students':report,'selection':json.loads((W/'selection.json').read_text(encoding='utf8')),'visual_review':'pending'},ensure_ascii=False,indent=2),encoding='utf8')
print(json.dumps(report,ensure_ascii=False))
