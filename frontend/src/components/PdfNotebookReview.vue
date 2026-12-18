<script setup lang="ts">
import { computed, ref, watch, onBeforeUnmount } from 'vue'
import client from '@/api/client'
import type { PdfRegion } from '@/api/examPdf'
import NotebookPdfClip from './NotebookPdfClip.vue'
type Clip = { source: string; bounds: PdfRegion; printedNumber: PdfRegion; reviewed: true }
type Item = { questionId: number; source: string; regions: PdfRegion[] }
type Form = { id: string; version: string; title: string; pages: number; questionPages: number; items: Item[] }
type Area = { bounds: PdfRegion; printedNumber: PdfRegion; confident: boolean }
type Side = 'question' | 'solution'
type Preview = { layouts?: Record<string, Record<Side, Record<string, Area>>>; revision: string; forms: Form[]; errors: Record<number, number[]> }
const props = defineProps<{ testId: number; roster: { studentId: number; studentName: string; submitted: boolean }[] }>()
const emit = defineEmits<{ created: [] }>()
const base = () => '/tests/' + props.testId + '/print-notebooks'
const preview = ref<Preview>()
const choices = ref<Record<number, string>>({})
const checked = ref<Record<string, Clip>>({})
const error = ref('')
const busy = ref(false)
const selected = ref('')
const side = ref<'question' | 'solution'>('question')
const page = ref(1)
const image = ref('')
const requestKey = ref('')
let serial = 0
let alive = true
const students = computed(() => props.roster.filter(s => s.submitted && preview.value?.errors[s.studentId]?.length))
const targets = computed(() => students.value.flatMap(s => {
  const form = preview.value?.forms.find(f => f.id === choices.value[s.studentId])
  return form ? [{ studentId: s.studentId, packageId: form.id, version: form.version }] : []
}))
const tasks = computed(() => (preview.value?.forms || []).flatMap(form => {
  const ids = new Set(targets.value.filter(s => s.packageId === form.id).flatMap(s => preview.value!.errors[s.studentId]))
  return form.items.filter(item => ids.has(item.questionId)).map(item => ({ form, item, key: form.id + ':' + item.questionId }))
}))
const current = computed(() => tasks.value.find(t => t.key === selected.value))
const key = computed(() => selected.value + ':' + side.value)
const complete = computed(() => tasks.value.filter(t => checked.value[t.key+':question'] && checked.value[t.key+':solution']))
const pages = computed(() => {
  if (!current.value) return []
  const f = current.value.form
  return Array.from({length:f.pages}, (_,i) => i+1).filter(p => side.value === 'question' ? p <= f.questionPages : p > f.questionPages)
})
const drafts = ref<Record<string,Clip>>({})
const origins = ref<Record<string,string>>({})
const storageFailed = ref(false)
const proposed = computed(() => drafts.value[key.value])
const suggestion = computed(() => proposed.value?.bounds ?? (side.value === 'question' ? current.value?.item.regions[0] : undefined))
function cacheKey(form: Form, item: Item, part: Side) {
  return ['notebook-area-v1', form.id, form.version, item.questionId, part].join(':')
}
function remember(form: Form, item: Item, part: Side, clip: Clip) {
  origins.value[key.value] = '직접 확인'
  try {
    localStorage.setItem(cacheKey(form,item,part),JSON.stringify({bounds:clip.bounds,printedNumber:clip.printedNumber}))
  } catch { storageFailed.value = true }
}
function validArea(area: Area, form: Form, part: Side) {
  const b=area?.bounds, m=area?.printedNumber
  return [b,m].every(r=>r && Number.isInteger(r.page) && r.page>0 && r.page<=form.pages &&
    (r.page<=form.questionPages)===(part==='question') && [r.x,r.y,r.width,r.height].every(Number.isFinite) &&
    r.x>=0 && r.y>=0 && r.width>0 && r.height>0 && r.x+r.width<=1 && r.y+r.height<=1) &&
    b.page===m.page && m.x>=b.x && m.y>=b.y && m.x+m.width<=b.x+b.width+1e-9 && m.y+m.height<=b.y+b.height+1e-9 &&
    m.width<=b.width*.25 && m.height<=.06 && m.x<=b.x+b.width*.25 && m.y<=b.y+b.height*.25
}
function restore(data: Preview) {
  drafts.value = {}
  origins.value = {}
  for (const form of data.forms) for (const item of form.items) {
    if (item.regions.length!==1) continue
    for (const part of ['question','solution'] as const) {
      const id = form.id+':'+item.questionId+':'+part
      let area = data.layouts?.[form.id]?.[part]?.[item.source]
      let saved = false
      try {
        const raw = localStorage.getItem(cacheKey(form,item,part))
        if (raw) {
          const cached = JSON.parse(raw)
          if (validArea(cached,form,part)) { area=cached; saved=true }
        }
      } catch { storageFailed.value=true }
      if (!area || !validArea(area,form,part)) continue
      const {bounds,printedNumber} = area
      const clip: Clip = { source:item.source,bounds,printedNumber,reviewed:true }
      drafts.value[id]=clip
      if (saved || (area.confident && (part==='solution' || bounds.page===item.regions[0]!.page))) {
        checked.value[id]=clip
        origins.value[id]=saved?'저장한 영역':'자동 인식'
      }
    }
  }
}
function advance() {
  const next = tasks.value.find(t => !checked.value[t.key+':question'] || !checked.value[t.key+':solution'])
  selected.value = next?.key ?? tasks.value[0]?.key ?? ''
  side.value = next && checked.value[next.key+':question'] ? 'solution' : 'question'
}
function numbering(studentId: number) {
  const form = preview.value?.forms.find(f => f.id === choices.value[studentId])
  if (!form) return ''
  return preview.value?.errors[studentId]?.map((id, i) =>
    form.items.find(item => item.questionId === id)?.source + '→' + (i + 1)).join(' · ')
}
function message(e: unknown) {
  return (e as { response?: {data?: {message?: string}} }).response?.data?.message || '시험 자료와 연결 상태를 확인해 주세요.'
}
async function load() {
  busy.value = true
  preview.value = undefined
  error.value = ''
  checked.value = {}
  selected.value = ''
  side.value = 'question'
  clearImage()
  try {
    const { data } = await client.get<Preview>(base()+'/pdf')
    if (!alive) return
    restore(data)
    preview.value = data
    choices.value = Object.fromEntries(students.value.map(s => [s.studentId, data.forms.length === 1 ? data.forms[0]!.id : '']))
    requestKey.value = crypto.randomUUID()
  } catch (e) { error.value = message(e) }
  finally { busy.value = false }
}
function clearImage() {
  serial++
  if (image.value) URL.revokeObjectURL(image.value)
  image.value = ''
}
onBeforeUnmount(() => { alive = false; clearImage() })
watch(tasks, list => {
  if (!list.some(t => t.key === selected.value)) advance()
  requestKey.value = crypto.randomUUID()
})
watch(key, () => { page.value = checked.value[key.value]?.bounds.page ?? suggestion.value?.page ?? pages.value[0] ?? 1 })
watch([key,page,preview], async () => {
  clearImage()
  const t = current.value
  if (!t || !pages.value.includes(page.value) || checked.value[key.value] || t.item.regions.length !== 1) return
  const seq = serial
  error.value = ''
  try {
    const res = await client.get<Blob>(base()+'/pdf/'+t.form.id+'/'+page.value,{responseType:'blob'})
    if (alive && seq === serial) image.value = URL.createObjectURL(res.data)
  } catch (e) { if (seq===serial) error.value = message(e) }
})
function accept(clip: Clip) {
  checked.value[key.value] = clip
  requestKey.value = crypto.randomUUID()
  clearImage()
  if (current.value) remember(current.value.form, current.value.item, side.value, clip)
  advance()
}
function edit() {
  const old = checked.value[key.value]
  if (old) drafts.value[key.value] = old
  delete checked.value[key.value]
  requestKey.value = crypto.randomUUID()
  preview.value = { ...preview.value! }
}
async function create() {
  if (!preview.value || busy.value || !targets.value.length || complete.value.length !== tasks.value.length) return
  const clips = tasks.value.map(t => ({importId:t.form.id, questionId:t.item.questionId,
    pair:{source:t.item.source, question:checked.value[t.key+':question'], solution:checked.value[t.key+':solution']}}))
  busy.value = true
  try {
    await client.post(base(), { requestKey:requestKey.value, students:targets.value, pdf:{revision:preview.value.revision, clips} })
    emit('created')
  } catch (e) { error.value = message(e) }
  finally { busy.value = false }
}
void load()
</script>

<template>
  <section class="pdf-review">
    <p v-if="busy && !preview" role="status">문제와 해설에서 번호와 영역을 찾고 있습니다.</p>
    <strong>PDF 오답노트 · 시험지 확인</strong>
    <p>학생별 실제 시험지를 선택하세요. 같은 시험지의 같은 문항은 한 번만 확인합니다. 확정된 유형과 일치하는 개념·예제를 연결합니다. 자료가 없으면 직접 작성할 칸을 남깁니다.</p>
    <p>PDF 제작을 지원하는 최신 제작 PC 프로그램과 검증된 HWPX 양식이 필요합니다.</p>
    <button :disabled="busy" @click="load">채점 결과 다시 불러오기 · 선택 초기화</button>
    <p v-if="error" role="alert">{{ error }}</p>
    <template v-if="preview">
      <p v-if="!students.length">채점된 오답이나 부분점수 문항이 없습니다.</p>
      <label v-for="s in students" :key="s.studentId">{{ s.studentName }} · {{ preview.errors[s.studentId]?.length }}문항
        <select v-model="choices[s.studentId]" :disabled="busy">
          <option value="">제작 제외</option>
          <option v-for="(form,i) in preview.forms" :key="form.id" :value="form.id">{{ i === 0 ? '기본' : '대체 '+i }} · {{ form.title }}</option>
        </select>
      </label>
      <template v-if="current">
        <details>
          <summary>학생별 원본 번호 → 새 번호</summary>
          <p v-for="s in students.filter(s => choices[s.studentId])" :key="s.studentId">
            {{ s.studentName }} · {{ numbering(s.studentId) }}
          </p>
        </details>
        <strong>{{ targets.length }}명 · 문제와 해설 확인 {{ complete.length }}/{{ tasks.length }}</strong>
        <p v-if="complete.length === tasks.length" class="ready">문제와 해설이 모두 연결됐습니다. 바로 제작하거나 아래에서 영역을 수정할 수 있습니다.</p>
        <p v-else>확인할 문항 {{ tasks.length-complete.length }}개 · 다음 단이나 페이지에 이어지는 내용이 있는지 확인하세요.</p>
        <small>{{ storageFailed ? '브라우저 저장을 사용할 수 없어 이번 작업에만 적용됩니다.' : '직접 확인한 영역은 이 브라우저에서 같은 시험지에 재사용합니다.' }}</small>
        <select v-model="selected" aria-label="원본 문항">
          <option v-for="t in tasks" :key="t.key" :value="t.key">{{ complete.includes(t) ? '✓ ' : '' }}{{ t.form.title }} · {{ t.item.source }}번</option>
        </select>
        <p v-if="current.item.regions.length !== 1" role="alert">여러 영역에 걸친 문항입니다. HWPX 자료를 이용해 주세요.</p>
        <template v-else>
          <div>
            <button v-for="part in (['question','solution'] as const)" :key="part" :aria-pressed="part===side" @click="side=part">
              {{ part === 'question' ? '문제' : '해설' }} {{ checked[selected+':'+part] ? '✓' : '' }}
            </button>
            <select v-model="page" aria-label="PDF 페이지" :disabled="!!checked[key]">
              <option v-for="p in pages" :key="p" :value="p">{{ p }}쪽</option>
            </select>
          </div>
          <button v-if="checked[key]" @click="edit">{{ origins[key] }} · 영역 확인 및 수정</button>
          <NotebookPdfClip v-else-if="image" :key="key+page" :image="image" :page="page" :side="side"
            :source="current.item.source" :suggested="suggestion" :suggested-number="proposed?.printedNumber" @confirm="accept" />
          <p v-else-if="!error">페이지를 불러오는 중입니다.</p>
        </template>
        <button class="submit" :disabled="busy || complete.length !== tasks.length" @click="create">
          {{ targets.length }}명 오답노트 제작 요청
        </button>
      </template>
    </template>
  </section>
</template>

<style scoped>
.pdf-review { display:grid; gap:12px; grid-template-columns:minmax(0,1fr); margin:14px 0; color:#203348 }
.ready { background:#e8f6ef; color:#15543c; padding:12px; border-radius:8px; margin:0 }
details p { overflow-wrap:anywhere }
label { display:flex; align-items:center; justify-content:space-between; gap:8px }
label select { max-width:60% }
button,select { padding:9px; border:1px solid #b9c8d6; background:white; color:inherit; border-radius:6px; max-width:100% }
button:enabled { cursor:pointer }
button:disabled { opacity:.55 }
.submit,button[aria-pressed=true] { background:#175ca4; color:white }
[role=alert] { color:#a63212 }
</style>
