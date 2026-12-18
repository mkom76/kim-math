<script setup lang="ts">
import { computed, ref, watch, onBeforeUnmount } from 'vue'
import client from '@/api/client'
import type { PdfRegion } from '@/api/examPdf'
import NotebookPdfClip from './NotebookPdfClip.vue'
type Clip = { source: string; bounds: PdfRegion; printedNumber: PdfRegion; reviewed: true }
type Item = { questionId: number; source: string; regions: PdfRegion[] }
type Form = { id: string; version: string; title: string; pages: number; questionPages: number; items: Item[] }
type Preview = { revision: string; forms: Form[]; errors: Record<number, number[]> }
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
const suggestion = computed(() => side.value === 'question' ? current.value?.item.regions[0] : undefined)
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
  try {
    const { data } = await client.get<Preview>(base()+'/pdf')
    if (!alive) return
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
  if (!list.some(t => t.key === selected.value)) selected.value = list[0]?.key ?? ''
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
  const next = tasks.value.find(t => !checked.value[t.key+':question'] || !checked.value[t.key+':solution'])
  if (next) {
    selected.value = next.key
    side.value = checked.value[next.key+':question'] ? 'solution' : 'question'
  }
}
function edit() {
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
          <button v-if="checked[key]" @click="edit">확인한 영역 다시 지정</button>
          <NotebookPdfClip v-else-if="image" :key="key+page" :image="image" :page="page" :side="side"
            :source="current.item.source" :suggested="suggestion" @confirm="accept" />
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
details p { overflow-wrap:anywhere }
label { display:flex; align-items:center; justify-content:space-between; gap:8px }
label select { max-width:60% }
button,select { padding:9px; border:1px solid #b9c8d6; background:white; color:inherit; border-radius:6px; max-width:100% }
button:enabled { cursor:pointer }
button:disabled { opacity:.55 }
.submit,button[aria-pressed=true] { background:#175ca4; color:white }
[role=alert] { color:#a63212 }
</style>
