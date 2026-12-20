<script setup lang="ts">
import { computed, ref, onBeforeUnmount } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import client from '@/api/client'
import PdfNotebookReview from './PdfNotebookReview.vue'
import ExamAreaReview from './ExamAreaReview.vue'
const reviewOpen = ref(false)
const pdfOpen = ref(false)
const props = defineProps<{
  pdfAvailable?: boolean
  testId: number
  roster: { studentId: number; studentName: string; submitted: boolean }[]
}>()
type Material = { id: string; version: string; examId: number; title: string }
type Job = {
  id: string
  status: string
  createdAt: string
  students: number
  errorCode: string | null
  downloadable: boolean
}
type Worker = { id: string; name: string; revoked: boolean; lastSeen: string | null }
const visible = ref(false),
  busy = ref(false),
  materials = ref<Material[]>([]),
  jobs = ref<Job[]>([]),
  workers = ref<Worker[]>([])
const selections = ref<Record<number, string>>({}),
  token = ref(''),
  tokenVisible = ref(false),
  error = ref(''),
  requestKey = ref('')
const settingsOpen = ref(false), studentsOpen = ref(false), now = ref(Date.now())
const selectedCount = computed(() => props.roster.filter(s => s.submitted && selections.value[s.studentId]).length)
const connected = computed(() => workers.value.some(w => !w.revoked && w.lastSeen && now.value - new Date(w.lastSeen).getTime() < 90000))
let timer: ReturnType<typeof setTimeout> | undefined
const base = () => `/tests/${props.testId}/print-notebooks`
const label: Record<string, string> = {
  QUEUED: '제작 대기',
  RUNNING: '제작 중',
  NEEDS_REVIEW: '제작 완료 · 배치 확인 필요',
  FAILED: '제작 실패',
  EXPIRED: '보관기간 만료',
}
const reasons: Record<string, string> = {
  PDF_CHANGED: '채점 결과나 시험지, 제작 권한을 다시 확인해 주세요.',
  MATERIAL_MISSING: '자료 준비가 필요합니다.',
  BUILD_FAILED: '제작에 실패했습니다.',
  VALIDATION_FAILED: '파일 검사에 실패했습니다.',
  LEASE_RETRY_LIMIT: 'PC 연결을 확인하고 다시 요청하세요.',
}
function message(e: unknown) {
  return (
    (e as { response?: { data?: { message?: string } } }).response?.data?.message ||
    '연결 상태 또는 권한을 확인해 주세요.'
  )
}
async function refresh() {
  try {
    const [m, j, w] = await Promise.all([
      client.get<Material[]>(base() + '/materials'),
      client.get<Job[]>(base()),
      client.get<Worker[]>(base() + '/workers'),
    ])
    materials.value = m.data
    jobs.value = j.data
    workers.value = w.data
    now.value = Date.now()
    error.value = ''
  } catch (e) {
    error.value = message(e)
  }
}
async function poll() {
  await refresh()
  if (visible.value) timer = setTimeout(poll, 5000)
}
async function open() {
  visible.value = true
  settingsOpen.value = false
  studentsOpen.value = false
  await refresh()
  selections.value = Object.fromEntries(
    props.roster.filter((s) => s.submitted).map((s) => [s.studentId, materials.value.length === 1 ? materials.value[0]!.id : '']),
  )
  requestKey.value = crypto.randomUUID()
  if (timer) clearTimeout(timer)
  timer = setTimeout(poll, 5000)
}
function close() {
  pdfOpen.value = false
  if (timer) clearTimeout(timer)
  token.value = ''
  tokenVisible.value = false
}
async function create() {
  const students = props.roster
    .filter((s) => s.submitted && selections.value[s.studentId])
    .map((s) => {
      const m = materials.value.find((m) => m.id === selections.value[s.studentId])
      return { studentId: s.studentId, packageId: m?.id, version: m?.version }
    })
  if (!students.length) {
    ElMessage.warning('제작 대상과 시험 자료를 선택하세요.')
    return
  }
  busy.value = true
  try {
    await client.post(base(), { requestKey: requestKey.value, students })
    requestKey.value = crypto.randomUUID()
    ElMessage.success('제작 요청을 보냈습니다. PC가 연결되면 자동 제작됩니다.')
    await refresh()
  } catch (e) {
    ElMessage.error(message(e))
  } finally {
    busy.value = false
  }
}
async function register() {
  try {
    const { value } = await ElMessageBox.prompt(
      '이 반의 작업을 처리할 PC 이름을 입력하세요. 등록 키는 한 번만 표시됩니다.',
      '제작 PC 등록',
      { inputValidator: (v) => (!!v?.trim() && v.length <= 80) || '80자 이하 이름을 입력하세요.' },
    )
    const r = await client.post<{ token: string }>(base() + '/workers', { name: value })
    token.value = r.data.token
    await refresh()
  } catch (e) {
    if (e !== 'cancel' && e !== 'close') ElMessage.error(message(e))
  }
}
async function copyToken() {
  if (!token.value) return
  try {
    await navigator.clipboard.writeText(token.value)
    ElMessage.success('등록 키를 복사했습니다. 제작 PC 프로그램에 붙여넣으세요.')
  } catch {
    ElMessage.error('복사가 허용되지 않았습니다. 키 보기를 누른 뒤 직접 복사해 주세요.')
  }
}
async function revoke(w: Worker) {
  try {
    await ElMessageBox.confirm(`${w.name}의 제작 접근을 해제할까요?`, 'PC 연결 해제')
    await client.delete(base() + '/workers/' + w.id)
    await refresh()
  } catch (e) {
    if (e !== 'cancel' && e !== 'close') ElMessage.error(message(e))
  }
}
async function download(j: Job) {
  try {
    const r = await client.get(base() + `/${j.id}/download`, { responseType: 'blob' })
    const url = URL.createObjectURL(r.data)
    const a = document.createElement('a')
    a.href = url
    a.download = `오답노트_${props.testId}.zip`
    a.click()
    setTimeout(() => URL.revokeObjectURL(url), 1000)
  } catch (e) {
    ElMessage.error(message(e))
  }
}
onBeforeUnmount(close)
</script>
<template>
  <el-button type="primary" plain @click="open">오답노트 제작</el-button>
  <el-button v-if="pdfAvailable" @click="reviewOpen = true">PDF 영역 검수</el-button>
  <el-dialog v-model="reviewOpen" title="PDF 전체 문항 검수" width="min(1100px, 96vw)" top="4vh"
    destroy-on-close :close-on-click-modal="false">
    <ExamAreaReview v-if="reviewOpen" :key="testId" :test-id="testId"
      @saved="reviewOpen = false; ElMessage.success('전체 문항 영역을 서버에 저장했습니다.')" />
  </el-dialog>
  <el-dialog v-model="visible" title="오답노트 제작" width="min(760px, 95vw)" @closed="close">
    <el-alert v-if="error" :title="error" type="error" :closable="false" />
    <p>
      오답과 부분점수 문항을 포함합니다. 미제출·미채점 문항은 제외합니다. 학생별 시험지를 확인해
      주세요.
    </p>
    <el-button v-if="pdfAvailable" @click="pdfOpen = !pdfOpen">
      {{ pdfOpen ? 'PDF 제작 닫기' : 'PDF에서 오답 자동 연결' }}
    </el-button>
    <PdfNotebookReview v-if="pdfOpen && pdfAvailable" :key="testId" :test-id="testId" :roster="roster"
      @created="pdfOpen = false; ElMessage.success('PDF 오답노트 제작을 요청했습니다.'); refresh()" />
    <template v-if="!pdfOpen">
    <el-alert
      v-if="!materials.length && !pdfAvailable"
      title="자료 준비 필요: 제작 PC를 연결하고 이 시험의 개념·예제 자료를 등록하세요."
      type="warning"
      :closable="false"
    />
    <p v-if="materials.length">{{ selectedCount }}명 선택 · {{ materials.length === 1 ? materials[0]?.title : '학생별 시험지를 선택하세요' }}</p>
    <p role="status">{{ connected ? '제작 PC 연결됨 · 요청하면 자동으로 제작합니다.' : '제작 PC 연결 대기 · PC 프로그램이 실행되면 제작됩니다.' }}</p>
    <el-button @click="studentsOpen = !studentsOpen">{{ studentsOpen ? '학생 목록 접기' : '학생·시험지 변경' }}</el-button>
    <div v-show="studentsOpen || materials.length > 1" class="student-list">
      <div v-for="s in roster.filter((s) => s.submitted)" :key="s.studentId" class="student-row">
        <span>{{ s.studentName }}</span
        ><el-select v-model="selections[s.studentId]" placeholder="제외" style="width: 70%"
          ><el-option label="제작 제외" value="" /><el-option
            v-for="m in materials"
            :key="m.id"
            :label="m.title"
            :value="m.id"
        /></el-select>
      </div>
    </div>
    <el-button type="primary" :loading="busy" :disabled="!materials.length || !selectedCount" @click="create"
      >선택한 학생 오답노트 제작</el-button
    >
    </template>
    <p>제작 PC가 꺼져 있으면 대기합니다. 완성 파일은 30일간 보관합니다.</p>
    <div v-for="j in jobs" :key="j.id" class="job-row">
      <span
        >{{ new Date(j.createdAt).toLocaleString('ko-KR') }} · {{ j.students }}명 ·
        {{ label[j.status] || j.status
        }}<small v-if="j.errorCode">
          {{ reasons[j.errorCode] || '제작 상태를 확인해 주세요.' }}</small
        ></span
      ><el-button v-if="j.downloadable" @click="download(j)">ZIP 다운로드</el-button>
    </div>
    <el-divider />
    <el-button @click="settingsOpen = !settingsOpen">{{ settingsOpen ? '설정 닫기' : '제작 PC 설정' }}</el-button>
    <div v-show="settingsOpen">
    <el-button @click="register">이 반의 제작 PC 등록</el-button>
    <el-alert
      v-if="token"
      type="warning"
      :closable="false"
      title="등록 키를 제작 PC 설정에 입력하세요. 창을 닫으면 다시 표시되지 않습니다."
      >
      <el-input :model-value="token" readonly :type="tokenVisible ? 'text' : 'password'" aria-label="PC 등록 키" />
      <el-button @click="copyToken">등록 키 복사</el-button>
      <el-button @click="tokenVisible = !tokenVisible">{{ tokenVisible ? '키 숨기기' : '키 보기' }}</el-button>
    </el-alert>
    <div v-for="w in workers" :key="w.id" class="job-row">
      <span
        >{{ w.name }} ·
        {{
          w.revoked
            ? '해제됨'
            : w.lastSeen
              ? '최근 연결 ' + new Date(w.lastSeen).toLocaleString('ko-KR')
              : '연결 대기'
        }}</span
      ><el-button v-if="!w.revoked" @click="revoke(w)">연결 해제</el-button>
    </div>
    </div>
  </el-dialog>
</template>
<style scoped>
.student-list {
  max-height: 280px;
  overflow: auto;
  margin: 12px 0;
}
.student-row,
.job-row {
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 12px;
  padding: 8px 0;
}
.job-row {
  border-bottom: 1px solid #eee;
  flex-wrap: wrap;
}
small {
  display: block;
  color: #b54c22;
}
</style>
