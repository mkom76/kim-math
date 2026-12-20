<script setup lang="ts">
import { computed, onBeforeUnmount, ref, watch } from 'vue'
import client from '@/api/client'
import type { PdfRegion } from '@/api/examPdf'
import NotebookPdfClip from './NotebookPdfClip.vue'
import { cacheKey, extendArea, validArea, type Clip, type Form, type Item, type Area, type Side } from './notebookAreas'

type Sheet = { suggestions?: Record<Side, Record<string,Area>>; form: Form; revision: string | null; layout: Record<Side, Record<string,Area>> }
type Cell = { detected?: Area; side: Side; item: Item; area?: Area; ready: boolean; thumb?: string[]; failed?: boolean }
type Row = { item: Item; question: Cell; solution: Cell }
const props = defineProps<{testId: number}>()
const emit = defineEmits<{saved:[]}>()
const base = '/tests/'+props.testId+'/print-notebooks/pdf'
const sheet = ref<Sheet>()
const rows = ref<Row[]>([])
const error = ref('')
const saving = ref(false)
const loading = ref(false)
const edited = ref(false)
const pendingOnly = ref(false)
const recommendedOnly = ref(false)
const active = ref<Cell>()
const page = ref(1)
const image = ref('')
const editorError = ref('')
const sides = ['question','solution'] as const
const labels = { question:'문제', solution:'해설' }
const pending = (row:Row) => sides.some(side=>!row[side].ready || !row[side].thumb)
const remaining = computed(()=>rows.value.filter(pending).length)
const visible = computed(()=>recommendedOnly.value ? recommendedRows.value : pendingOnly.value ? rows.value.filter(pending) : rows.value)
const pages = computed(()=> {
  const form = sheet.value?.form
  return form ? Array.from({length:form.pages},(_,i)=>i+1)
    .filter(p => (p<=form.questionPages)===(active.value?.side==='question')) : []
})
let run=0, editRun=0
function release() {
  if (image.value) URL.revokeObjectURL(image.value)
  image.value=''
}
onBeforeUnmount(()=>{run++;editRun++;release()})
function cell(data: Sheet, item: Item, side: Side): Cell {
  let area=data.layout[side]?.[item.source]
  let saved=false
  if (!data.revision) {
    try {
      const raw=localStorage.getItem(cacheKey(data.form,item,side))
      if (raw && validArea(JSON.parse(raw),data.form,side)) { area=JSON.parse(raw); saved=true }
    } catch { /* Browser storage is optional. */ }
  }
  if (!area || !validArea(area,data.form,side)) return {item,side,ready:false}
  const aligned=side==='solution'||item.regions[0]?.page===area.bounds.page
  const detected=data.suggestions?.[side]?.[item.source] ?? data.layout[side]?.[item.source]
  return {item,side,area,detected,ready:!!data.revision || saved || (area.confident && aligned && item.regions.length===1)}
}
async function fetchPage(p:number) {
  const {data}=await client.get<Blob>(base+'/'+sheet.value!.form.id+'/'+p,{responseType:'blob'})
  return URL.createObjectURL(data)
}
function thumbnail(img: HTMLImageElement, b: PdfRegion, m?: PdfRegion) {
  const w=img.naturalWidth, h=img.naturalHeight
  const scale=Math.min(1,760/(w*b.width),1400/(h*b.height))
  const canvas=document.createElement('canvas')
  canvas.width=Math.ceil(w*b.width*scale)
  canvas.height=Math.ceil(h*b.height*scale)
  const ctx=canvas.getContext('2d')!
  ctx.drawImage(img,b.x*w,b.y*h,b.width*w,b.height*h,0,0,canvas.width,canvas.height)
  ctx.fillStyle='#fff'
  if(m) ctx.fillRect((m.x-b.x)*w*scale,(m.y-b.y)*h*scale,m.width*w*scale,m.height*h*scale)
  return canvas.toDataURL('image/jpeg',.9)
}
async function paint(cells: Cell[], seqValid:()=>boolean) {
  const groups = new Map<number, {cell:Cell; region:PdfRegion; index:number}[]>()
  for (const cell of cells) {
    if (!cell.area) continue
    const regions=[cell.area.bounds,...(cell.area.continuations ?? [])]
    cell.thumb=regions.map(()=> '')
    cell.failed=false
    regions.forEach((region,index)=>{
      if(!groups.has(region.page)) groups.set(region.page,[])
      groups.get(region.page)!.push({cell,region,index})
    })
  }
  for (const [p,items] of groups) {
    if (!seqValid()) return
    let url=''
    try {
      url=await fetchPage(p)
      if (!seqValid()) return
      const img=new Image()
      img.src=url
      await img.decode()
      for(const {cell,region,index} of items) {
        if(cell.thumb) cell.thumb[index]=thumbnail(img,region,index===0 ? cell.area?.printedNumber : undefined)
      }
    } catch {
      for(const {cell} of items) { cell.failed=true; cell.thumb=undefined }
    } finally { if(url) URL.revokeObjectURL(url) }
  }
}
async function load() {
  const seq=++run
  error.value=''
  loading.value=true
  sheet.value=undefined
  rows.value=[]
  pendingOnly.value=false
  recommendedOnly.value=false
  edited.value=false
  try {
    const {data}=await client.get<Sheet>(base+'/areas')
    if (seq!==run) return
    sheet.value=data
    rows.value=data.form.items.map(item=>({item,question:cell(data,item,'question'),solution:cell(data,item,'solution')}))
    // Decode each full page only once, retaining only small previews.
    await paint(rows.value.flatMap(row=>[row.question,row.solution]),()=>seq===run)
  } catch { error.value='시험지 영역을 불러오지 못했습니다. 시험과 접근 권한을 확인해 주세요.' }
  finally { if(seq===run) loading.value=false }
}
function fallback(c:Cell):PdfRegion|undefined {
  return c.area?.bounds ?? (c.side==='question'?c.item.regions[0]:undefined)
}
function suggestion(c:Cell) {
  if (!c.area || !c.detected || !sheet.value || !validArea(c.detected,sheet.value.form,c.side)) return
  const extended=extendArea(c.area,c.detected)
  if (extended && validArea(extended,sheet.value.form,c.side)) return extended
}
const recommendedRows=computed(()=>rows.value.filter(row=>sides.some(side=>suggestion(row[side]))))
function open(c:Cell) {
  active.value=c
  page.value=fallback(c)?.page ?? pages.value[0] ?? 1
}
watch([active,page],async()=>{
  const seq=++editRun
  release()
  editorError.value=''
  if(!active.value) return
  try {
    const url=await fetchPage(page.value)
    if(seq===editRun) image.value=url
    else URL.revokeObjectURL(url)
  } catch { if(seq===editRun) editorError.value='페이지를 불러오지 못했습니다.' }
})
async function accept(clip:Clip) {
  const c=active.value
  if(!c || !image.value) return
  editorError.value=''
  const updated={...c,area:{bounds:clip.bounds,printedNumber:clip.printedNumber,continuations:clip.continuations,confident:true},ready:true}
  const seq=editRun
  try {
    await paint([updated],()=>seq===editRun)
    if(updated.failed) throw new Error()
    if(seq!==editRun) return
    Object.assign(c,updated)
    edited.value=true
    active.value=undefined
  } catch { editorError.value='미리보기를 만들지 못했습니다. 창을 닫고 다시 열어 주세요.' }
}
function confirmRow(row:Row) {
  if(row.question.thumb && row.solution.thumb) {
    row.question.ready=row.solution.ready=true
    edited.value=true
  }
}
async function save() {
  const data=sheet.value
  if(!data || !rows.value.length || remaining.value || saving.value || loading.value || active.value) return
  const pairs=rows.value.map(row=>{
    const source=row.item.source
    function clip(side:Side) {
      const {bounds,printedNumber,continuations}=row[side].area!
      return {source,bounds,printedNumber,continuations,reviewed:true}
    }
    return {source,question:clip('question'),solution:clip('solution')}
  })
  saving.value=true
  error.value=''
  try {
    await client.put(base+'/areas',{importId:data.form.id,version:data.form.version,revision:data.revision,multiRegion:true,pairs})
    emit('saved')
  } catch(e) {
    const res=(e as {response?:{status?:number;data?:{message?:string}}}).response
    error.value=res?.status===409?'다른 곳에서 변경되어 저장하지 않았습니다. 다시 불러와 확인하세요.':
      res?.data?.message || '저장하지 못했습니다. 번호와 영역 중복을 확인하세요.'
  } finally { saving.value=false }
}
void load()
</script>

<template>
  <section class="sheet">
    <header v-if="sheet">
      <div>
        <strong>{{ sheet.form.title }}</strong>
        <p>{{ sheet.revision ? '서버 확정본' : '첫 검수' }} · 전체 {{ rows.length }}문항 · {{ loading ? '미리보기 준비 중' : '확인 필요 '+remaining+'문항' }}
          {{ edited ? ' · 저장 전 변경 있음' : '' }}</p>
      </div>
      <button :aria-pressed="pendingOnly" :disabled="loading || saving" @click="recommendedOnly=false; pendingOnly=!pendingOnly">{{ pendingOnly?'전체 보기':'확인 필요만' }}</button>
      <button v-if="recommendedRows.length || recommendedOnly" :aria-pressed="recommendedOnly" :disabled="loading || saving"
        @click="pendingOnly=false; recommendedOnly=!recommendedOnly">{{ recommendedOnly?'전체 보기':'보정 추천만 ('+recommendedRows.length+')' }}</button>
      <button class="primary" :disabled="loading || saving || !!active || !!remaining || !rows.length || (!!sheet.revision && !edited)" @click="save">
        {{ saving?'저장 중…':'전체 확정 및 서버 저장' }}
      </button>
    </header>
    <p v-if="error" role="alert">{{ error }} <button :disabled="loading || saving" @click="load">다시 불러오기</button></p>
    <p v-if="loading" role="status">문제와 해설을 원본 페이지별로 불러오고 있습니다.</p>
    <template v-if="sheet">
      <p>번호를 가린 결과입니다. 이미지를 누르면 원본을 확대하고 영역을 수정할 수 있습니다. 정상 문항은 한 번에 확정되며 저장한 영역은 모든 학생과 다른 PC에서도 사용됩니다.</p>
      <div class="list">
        <p v-if="!visible.length && !loading">{{ remaining ? '다른 확인 필요 문항이 있습니다. 전체 보기를 눌러 주세요.' : '확인할 문항이 없습니다. 전체 확정 및 서버 저장을 눌러 주세요.' }}</p>
        <article v-for="row in visible" :key="row.item.questionId">
          <div class="row-title">
            <strong>{{ row.item.source }}번</strong>
            <span :class="{warn:pending(row)}">{{ pending(row)?'확인 필요':sheet.revision&&!edited?'확정됨':'정상' }}</span>
            <button v-if="pending(row) && row.question.thumb && row.solution.thumb" :disabled="saving || loading" @click="confirmRow(row)">이대로 확인</button>
          </div>
          <button v-for="side in sides" :key="side" class="tile" :disabled="saving || loading" @click="open(row[side])">
            <b>{{ labels[side] }} {{ row[side].area ? row[side].area!.bounds.page+'쪽':'' }}
              <span v-if="suggestion(row[side])" class="warn">상하단·연결 보정 추천</span>
              <span v-if="!row[side].ready" class="warn">확인 필요</span>
            </b>
            <template v-if="row[side].thumb">
              <small v-if="row[side].thumb!.length>1">{{ row[side].thumb!.length }}개 영역 연결</small>
              <template v-for="(url,i) in row[side].thumb" :key="i">
                <img v-if="url" :src="url" :alt="row.item.source+'번 '+labels[side]+' 영역 '+(i+1)" />
              </template>
            </template>
            <span v-else>{{ row[side].failed?'다시 열기':row[side].area?'불러오는 중…':'영역 지정' }}</span>
          </button>
        </article>
      </div>
    </template>
    <el-dialog :model-value="!!active" append-to-body width="min(900px,96vw)" top="3vh" title="영역 확인 및 수정" @close="active=undefined">
      <template v-if="active">
        <label>원본 페이지 <select v-model="page"><option v-for="p in pages" :key="p" :value="p">{{ p }}쪽</option></select></label>
        <p>다음 단이나 페이지로 이어지면 ‘영역 추가’를 누른 뒤 이어지는 부분을 선택하세요. 첫 영역에만 번호를 지정합니다.</p>
        <p v-if="editorError" role="alert">{{ editorError }}</p>
        <NotebookPdfClip :recommended="suggestion(active)" :key="active.item.source+active.side" :continuations="active.area?.continuations" @navigate="page=$event" :image="image" :source="active.item.source" :side="active.side"
          :page="page" :suggested="fallback(active)" :suggested-number="active.area?.printedNumber" @confirm="accept" />
      </template>
    </el-dialog>
  </section>
</template>

<style scoped>
.sheet { color:#19344b }
header,.row-title { display:flex;align-items:center;flex-wrap:wrap;gap:10px }
header div { flex:1; min-width:200px }
header p { margin:5px 0 }
button,select { padding:9px 12px;border-radius:7px;border:1px solid #c6d5e1;color:inherit;background:white;cursor:pointer }
button:hover:enabled,button[aria-pressed=true] { background:#eef6ff;border-color:#3174b7 }
button.primary { background:#175ca4;color:white }
button.primary:hover:enabled { background:#104981 }
button:disabled { opacity:.58;cursor:default }
.list { max-height:64vh;overflow:auto;padding-right:6px }
article { display:grid;grid-template-columns:repeat(2,minmax(0,1fr));gap:12px;padding:16px 0;border-top:1px solid #dbe4ec }
.row-title { grid-column:1/-1 }
.row-title strong {font-size:17px}
.row-title button {margin-left:auto}
.row-title span {color:#157451}
.warn,[role=alert],.row-title .warn { color:#ab4a08 }
.tile { display:flex;flex-direction:column;text-align:left;gap:10px;min-height:105px;align-items:center }
.tile b {align-self:stretch}
img { max-width:100%;max-height:300px;object-fit:contain }
@media(max-width:580px){article{grid-template-columns:minmax(0,1fr)}.list{max-height:55vh}}
</style>
