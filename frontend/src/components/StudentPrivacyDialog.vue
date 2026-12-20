<script setup lang="ts">
import { computed, onBeforeUnmount, ref, watch } from 'vue'
import { ElMessage } from 'element-plus'
import {
  studentPrivacyAPI, type PrintNotebookCleanup, type PrintNotebookFileDeletion, type Student,
  type StudentPrivacyPreview, type StudentPrivacyPrintNotebooks, type StudentPrivacyReason,
} from '@/api/client'

const props = defineProps<{ visible: boolean; student: Student | null }>()
const emit = defineEmits<{
  'update:visible': [value: boolean]
  updated: []
}>()

const selectedStudent = ref<Student | null>(null)
const expiredStudents = ref<Student[]>([])
const listing = ref(false)
const previewing = ref(false)
const processing = ref(false)
const errorMessage = ref('')
const reason = ref<StudentPrivacyReason | ''>('')
const preview = ref<StudentPrivacyPreview | null>(null)
const identityVerified = ref(false)
const printNotebookAcknowledged = ref(false)
const confirmation = ref('')
const lifecycleAction = ref<'withdraw' | 'restore' | null>(null)
const lifecycleConfirmation = ref('')
let revision = 0
const files = ref<PrintNotebookFileDeletion[]>([])
const filesLoading = ref(false)
const retryingFileId = ref<number | null>(null)
const fileConfirmations = ref<Record<number, string>>({})
const filesError = ref('')
const filesNotice = ref('')
const purgeNotice = ref('')
let filesRevision = 0
let filesRequestRevision = 0

const busy = computed(() => listing.value || previewing.value || processing.value || filesLoading.value || retryingFileId.value !== null)
const dialogVisible = computed({
  get: () => props.visible,
  set: (value) => { if (!busy.value) emit('update:visible', value) },
})
const ongoingEnrollments = computed(() => selectedStudent.value?.enrollments?.filter(
  enrollment => enrollment.status === 'ACTIVE' || enrollment.status === 'SCHEDULED',
) ?? [])
const canPreview = computed(() => Boolean(selectedStudent.value?.id && reason.value && !busy.value))
const canPurge = computed(() => Boolean(
  preview.value?.eligible && preview.value.studentId === selectedStudent.value?.id &&
  preview.value.reason === reason.value && identityVerified.value &&
  printNotebooks.value && (printNotebooks.value.jobs === 0 || printNotebookAcknowledged.value) &&
  confirmation.value === String(selectedStudent.value?.id) && !busy.value,
))
const canChangeLifecycle = computed(() => Boolean(
  selectedStudent.value?.id && lifecycleAction.value &&
  lifecycleConfirmation.value === String(selectedStudent.value.id) && !busy.value &&
  (lifecycleAction.value === 'restore' || ongoingEnrollments.value.length === 0),
))
const visibleImpacts = computed(() => preview.value?.impacts.filter(impact => impact.count > 0) ?? [])
const printNotebooks = computed(() => isPrintNotebooks(preview.value?.printNotebooks) ? preview.value.printNotebooks : null)

const isRecord = (value: unknown): value is Record<string, unknown> => typeof value === 'object' && value !== null
const isCount = (value: unknown): value is number => typeof value === 'number' && Number.isSafeInteger(value) && value >= 0
const isPrintNotebooks = (value: unknown): value is StudentPrivacyPrintNotebooks => isRecord(value) &&
  typeof value.revision === 'string' && value.revision.trim().length > 0 &&
  isCount(value.jobs) && isCount(value.studentCopies) && isCount(value.files) &&
  isCount(value.sharedJobs) && isCount(value.otherStudentCopies)
const isCleanup = (value: unknown): value is PrintNotebookCleanup => isRecord(value) && (
  (value.status === 'COMPLETED' && value.pendingFiles === 0) ||
  (value.status === 'PENDING' && isCount(value.pendingFiles) && value.pendingFiles > 0) ||
  (value.status === 'UNKNOWN' && value.pendingFiles === null)
)
const isFileDeletion = (value: unknown): value is PrintNotebookFileDeletion => isRecord(value) &&
  isCount(value.id) && value.id > 0 && typeof value.createdAt === 'string' &&
  !Number.isNaN(Date.parse(value.createdAt)) && isCount(value.attempts) &&
  (value.lastFailure === null || typeof value.lastFailure === 'string')
const isImpacts = (value: unknown) => Array.isArray(value) && value.every(impact =>
  isRecord(impact) && typeof impact.key === 'string' && typeof impact.label === 'string' && isCount(impact.count),
)
const errorText = (error: unknown, fallback: string) => {
  if (isRecord(error) && isRecord(error.response) && isRecord(error.response.data) &&
    typeof error.response.data.message === 'string' && error.response.data.message.trim()) return error.response.data.message
  return fallback
}

const clearPreview = () => {
  revision++
  previewing.value = false
  preview.value = null
  identityVerified.value = false
  printNotebookAcknowledged.value = false
  confirmation.value = ''
  errorMessage.value = ''
}

const selectStudent = (student: Student | null) => {
  clearPreview()
  selectedStudent.value = student
  reason.value = props.student ? '' : 'RETENTION_EXPIRED'
  lifecycleAction.value = null
  lifecycleConfirmation.value = ''
}

const showError = (error: unknown, fallback: string) => {
  const message = errorText(error, fallback)
  errorMessage.value = message
  ElMessage.error(message)
}

const loadFiles = async () => {
  const scope = filesRevision
  const request = ++filesRequestRevision
  filesLoading.value = true
  filesError.value = ''
  try {
    const { data }: { data: unknown } = await studentPrivacyAPI.getPrintNotebookFiles()
    if (scope !== filesRevision || request !== filesRequestRevision || !props.visible) return
    if (!Array.isArray(data) || !data.every(isFileDeletion)) {
      filesError.value = '서버 ZIP 정리 대기 목록을 확인할 수 없습니다. 새로고침 후 다시 확인하세요. 완료된 것으로 판단하지 마세요.'
      return
    }
    files.value = data
    fileConfirmations.value = {}
  } catch (error) {
    if (scope === filesRevision && request === filesRequestRevision && props.visible) {
      filesError.value = errorText(error, '서버 ZIP 정리 대기 목록을 불러오지 못했습니다. 정리 완료 여부는 확인되지 않았습니다.')
    }
  } finally {
    if (scope === filesRevision && request === filesRequestRevision) filesLoading.value = false
  }
}

const retryFile = async (file: PrintNotebookFileDeletion) => {
  if (busy.value || filesError.value || fileConfirmations.value[file.id] !== String(file.id)) return
  const scope = filesRevision
  retryingFileId.value = file.id
  filesNotice.value = ''
  try {
    const { data }: { data: unknown } = await studentPrivacyAPI.retryPrintNotebookFile(file.id, file.id)
    if (scope !== filesRevision || !props.visible) return
    if (!isCleanup(data) || data.status === 'UNKNOWN') {
      filesNotice.value = '서버 ZIP 정리 결과를 확인하지 못했습니다. 완료된 것으로 판단하지 말고 대기 목록을 새로고침하세요.'
      ElMessage.warning(filesNotice.value)
    } else if (data.status === 'PENDING') {
      filesNotice.value = `서버 ZIP ${data.pendingFiles}건이 아직 정리 대기 중입니다. 실패 내용을 확인한 후 다시 시도하세요.`
      ElMessage.warning(filesNotice.value)
    } else {
      ElMessage.success('서버 ZIP 정리를 완료했습니다.')
    }
    await loadFiles()
  } catch (error) {
    if (scope === filesRevision && props.visible) {
      filesError.value = errorText(error, '서버 ZIP 정리를 재시도하지 못했습니다. 완료 여부는 확인되지 않았습니다.')
      ElMessage.error(filesError.value)
    }
  } finally {
    if (scope === filesRevision) retryingFileId.value = null
  }
}

const loadExpired = async () => {
  const requestRevision = ++revision
  listing.value = true
  expiredStudents.value = []
  errorMessage.value = ''
  try {
    const response = await studentPrivacyAPI.getExpired()
    if (revision === requestRevision && props.visible) expiredStudents.value = response.data
  } catch (error) {
    if (revision === requestRevision && props.visible) showError(error, '보유기간 만료 대상을 불러오지 못했습니다.')
  } finally {
    if (revision === requestRevision) listing.value = false
  }
}

watch(() => [props.visible, props.student] as const, ([visible, student]) => {
  filesRevision++
  filesLoading.value = false
  retryingFileId.value = null
  files.value = []
  filesError.value = ''
  filesNotice.value = ''
  purgeNotice.value = ''
  fileConfirmations.value = {}
  listing.value = false
  selectStudent(student)
  if (visible) {
    loadFiles()
    if (!student) loadExpired()
  }
}, { immediate: true })
watch(reason, clearPreview, { flush: 'sync' })
onBeforeUnmount(() => { revision++; filesRevision++ })

const createPreview = async () => {
  if (!canPreview.value || !selectedStudent.value?.id || !reason.value) return
  const studentId = selectedStudent.value.id
  const selectedReason = reason.value
  const requestRevision = ++revision
  previewing.value = true
  preview.value = null
  identityVerified.value = false
  printNotebookAcknowledged.value = false
  confirmation.value = ''
  errorMessage.value = ''
  try {
    const response = await studentPrivacyAPI.preview(studentId, { reason: selectedReason })
    if (revision !== requestRevision || !props.visible) return
    if (response.data.studentId !== studentId || response.data.reason !== selectedReason) {
      showError(null, '확인한 학생과 파기 대상이 다릅니다. 다시 확인해주세요.')
      return
    }
    if (!isImpacts(response.data.impacts) || !Array.isArray(response.data.blockers) ||
      !response.data.blockers.every(blocker => typeof blocker === 'string') ||
      typeof response.data.eligible !== 'boolean' || typeof response.data.accountWillBeDeleted !== 'boolean' ||
      typeof response.data.kakaoUnlinkRequired !== 'boolean') {
      showError(null, '파기 영향 응답을 확인할 수 없습니다. 화면을 새로고침한 뒤 다시 확인해주세요.')
      return
    }
    preview.value = response.data
  } catch (error) {
    if (revision === requestRevision && props.visible) showError(error, '파기 영향을 확인하지 못했습니다.')
  } finally {
    if (revision === requestRevision) previewing.value = false
  }
}

const changeLifecycle = async () => {
  if (!canChangeLifecycle.value || !selectedStudent.value?.id || !lifecycleAction.value) return
  const studentId = selectedStudent.value.id
  const action = lifecycleAction.value
  const requestRevision = ++revision
  processing.value = true
  errorMessage.value = ''
  try {
    const response = await studentPrivacyAPI[action](studentId, studentId)
    emit('updated')
    if (revision !== requestRevision || !props.visible) return
    selectStudent(response.data)
    if (action === 'restore') expiredStudents.value = expiredStudents.value.filter(student => student.id !== studentId)
    ElMessage.success(action === 'withdraw' ? '최종 퇴원일을 기록했습니다.' : '재원 상태로 복귀했습니다. 반 배정은 별도로 진행해주세요.')
  } catch (error) {
    if (revision === requestRevision && props.visible) showError(error, '재원 상태를 변경하지 못했습니다.')
  } finally {
    processing.value = false
  }
}

const executePurge = async () => {
  if (!canPurge.value || !preview.value || !printNotebooks.value) return
  const studentId = preview.value.studentId
  const selectedReason = preview.value.reason
  const printNotebookRevision = printNotebooks.value.revision
  const requestRevision = ++revision
  processing.value = true
  errorMessage.value = ''
  try {
    const { data } = await studentPrivacyAPI.purge(studentId, {
      reason: selectedReason,
      identityVerified: true,
      confirmationStudentId: studentId,
      printNotebookRevision,
      printNotebookAcknowledged: printNotebookAcknowledged.value,
    })
    emit('updated')
    if (revision !== requestRevision || !props.visible) return
    const result: unknown = data
    if (!isRecord(result) || result.studentId !== studentId || !isPrintNotebooks(result.printNotebooks) ||
      !isImpacts(result.impacts) || typeof result.accountDeleted !== 'boolean' ||
      !('printNotebookDeletionBatchId' in result) ||
      !(result.printNotebookDeletionBatchId === null || typeof result.printNotebookDeletionBatchId === 'string') ||
      !isCleanup(result.printNotebookCleanup) || !isCount(result.kakaoUnlinkRequests)) {
      clearPreview()
      purgeNotice.value = '파기 요청의 처리 결과를 확인할 수 없습니다. 학생 목록과 서버 ZIP 정리 대기 목록을 다시 확인하세요. 파기 완료로 판단하지 마세요.'
      ElMessage.warning(purgeNotice.value)
      await loadFiles()
      return
    }
    const cleanup = result.printNotebookCleanup
    const notices: string[] = []
    switch (cleanup.status) {
      case 'COMPLETED': break
      case 'PENDING': notices.push(`서비스 DB의 학생 정보와 HWPX 제작 복사본은 파기했습니다. 서버 ZIP ${cleanup.pendingFiles}건은 정리 대기 중입니다. 아래에서 확인·재시도하세요.`); break
      case 'UNKNOWN': notices.push('서비스 DB의 학생 정보와 HWPX 제작 복사본은 파기했지만 서버 ZIP 정리 결과를 확인하지 못했습니다. 파일 정리 완료로 판단하지 말고 아래 대기 목록을 다시 확인하세요.'); break
      default: { const exhaustive: never = cleanup; return exhaustive }
    }
    if (result.kakaoUnlinkRequests > 0) notices.push(`서비스 DB의 학생 정보를 삭제했습니다. 카카오 연결 해제 ${result.kakaoUnlinkRequests}건은 대기 중입니다. 학생 관리의 '카카오 해제 대기'에서 별도로 실행해 주세요.`)
    purgeNotice.value = notices.join(' ')
    if (purgeNotice.value) ElMessage.warning(purgeNotice.value)
    else ElMessage.success('학생 개인정보를 파기했습니다.')
    expiredStudents.value = expiredStudents.value.filter(student => student.id !== studentId)
    selectStudent(null)
    if (props.student && !purgeNotice.value) emit('update:visible', false)
    else await loadFiles()
  } catch (error) {
    if (revision === requestRevision && props.visible) {
      preview.value = null
      identityVerified.value = false
      printNotebookAcknowledged.value = false
      confirmation.value = ''
      showError(error, '파기 요청 결과를 확인하지 못했습니다. 학생 목록과 서버 ZIP 정리 대기, 파기 영향을 다시 확인해주세요.')
    }
  } finally {
    processing.value = false
  }
}

const dateLabel = (value?: string) => value ? new Date(value).toLocaleDateString('ko-KR') : '기록 없음'
const fileFailureLabel = (failure: string | null) => {
  switch (failure) {
    case null: return '정리 대기 중'
    case 'FILE_DELETE_FAILED': return '파일 삭제 실패 — 서버 저장 위치·접근 권한 확인 필요'
    case 'STORAGE_NOT_CONFIGURED': return '서버 저장 위치 설정 필요'
    case 'LIVE_REFERENCE': return '다른 제작 작업에서 사용 중 — 저장 상태 점검 필요'
    default: return '정리 결과 점검 필요'
  }
}
</script>

<template>
  <el-dialog
    v-model="dialogVisible"
    :title="selectedStudent ? '학생 개인정보 관리' : '개인정보 파기·파일 정리'"
    width="min(620px, 94vw)"
    :close-on-click-modal="!busy"
    :close-on-press-escape="!busy"
    :show-close="!busy"
    destroy-on-close
  >
    <el-alert v-if="errorMessage" type="error" :closable="false" class="section-gap" data-test="privacy-error">
      {{ errorMessage }}
    </el-alert>
    <el-alert v-if="purgeNotice" type="warning" :closable="false" class="section-gap" data-test="purge-result-notice">
      {{ purgeNotice }}
    </el-alert>

    <template v-if="!selectedStudent">
      <p class="subtext">현재 학원의 최종 퇴원 후 3년이 지난 학생을 최대 100명까지 표시합니다. 자동으로 삭제하지 않습니다.</p>
      <div v-loading="listing">
        <el-empty v-if="!listing && !expiredStudents.length" description="보유기간이 만료된 학생이 없습니다." />
        <div v-for="student in expiredStudents" :key="student.id" class="expired-row">
          <div>
            <strong>{{ student.name }} #{{ student.id }}</strong>
            <div class="subtext">{{ student.school }} · {{ student.grade }} · 파기 기준일 {{ dateLabel(student.purgeAfter) }}</div>
          </div>
          <el-button :disabled="busy" size="small" data-test="review-expired" @click="selectStudent(student)">확인</el-button>
        </div>
      </div>
    </template>

    <template v-else>
      <el-button v-if="!props.student" link :disabled="busy" @click="selectStudent(null)">← 만료 대상 목록</el-button>
      <strong>{{ selectedStudent.name }} #{{ selectedStudent.id }}</strong>
      <p class="subtext">{{ selectedStudent.school }} · {{ selectedStudent.grade }}</p>

      <section class="privacy-section">
        <div class="status-row">
          <span>{{ selectedStudent.withdrawnAt ? '퇴원' : '재원' }}</span>
          <el-button
            v-if="selectedStudent.withdrawnAt"
            link type="primary" :disabled="busy" data-test="request-restore"
            @click="lifecycleAction = 'restore'; lifecycleConfirmation = ''"
          >재원 복귀</el-button>
          <el-button
            v-else
            link type="primary" :disabled="busy || ongoingEnrollments.length > 0" data-test="request-withdraw"
            @click="lifecycleAction = 'withdraw'; lifecycleConfirmation = ''"
          >최종 퇴원 확정</el-button>
        </div>
        <div v-if="selectedStudent.withdrawnAt" class="subtext">
          최종 퇴원일 {{ dateLabel(selectedStudent.withdrawnAt) }} · 파기 기준일 {{ dateLabel(selectedStudent.purgeAfter) }}
        </div>
        <p class="subtext">개별 반 종강·이동은 퇴원이 아닙니다. 모든 수강 중·예정 소속을 먼저 종료한 후 최종 퇴원을 확정하세요.</p>
        <template v-if="lifecycleAction">
          <p class="subtext">{{ lifecycleAction === 'withdraw' ? '지금부터 3년 보유기간이 시작됩니다.' : '퇴원일과 파기 기준일을 해제합니다. 반 배정은 별도로 진행합니다.' }}</p>
          <div class="confirmation-row">
            <el-input
              v-model="lifecycleConfirmation" :disabled="busy" data-test="lifecycle-confirmation"
              :placeholder="`학생 ID ${selectedStudent.id} 입력`" aria-label="재원 상태 변경 확인 학생 ID"
            />
            <el-button :disabled="!canChangeLifecycle" data-test="change-lifecycle" @click="changeLifecycle">
              {{ lifecycleAction === 'withdraw' ? '퇴원 확정' : '복귀 확정' }}
            </el-button>
          </div>
        </template>
      </section>

      <section class="privacy-section">
        <h4>개인정보 파기</h4>
        <p class="subtext">학생·보호자의 삭제 요청을 확인했거나 보유기간이 만료된 경우에만 진행합니다.</p>
        <el-select v-model="reason" :disabled="busy" placeholder="파기 사유 선택" data-test="privacy-reason" aria-label="개인정보 파기 사유" style="width: 100%">
          <el-option label="확인된 탈퇴·동의 철회·삭제 요청" value="USER_REQUEST" />
          <el-option label="최종 퇴원 후 3년 보유기간 만료" value="RETENTION_EXPIRED" />
        </el-select>
        <el-button :disabled="!canPreview" :loading="previewing" class="section-gap" data-test="preview-privacy" @click="createPreview">파기 영향 확인</el-button>

        <template v-if="preview">
          <el-alert v-if="!preview.eligible" type="error" :closable="false" class="section-gap">
            <div v-for="blocker in preview.blockers" :key="blocker">{{ blocker }}</div>
            <div v-if="!preview.blockers.length">현재 상태에서는 파기할 수 없습니다.</div>
          </el-alert>
          <ul class="impact-list">
            <li v-for="impact in visibleImpacts" :key="impact.key">{{ impact.label }}: {{ impact.count }}건</li>
          </ul>
          <div v-if="printNotebooks" data-test="print-notebook-impact">
            <h4>HWPX 오답노트도 함께 파기합니다</h4>
            <ul class="impact-list">
              <li>관련 제작 작업: {{ printNotebooks.jobs }}건 · 대상 학생 제작 복사본: {{ printNotebooks.studentCopies }}건</li>
              <li>등록된 서버 ZIP: {{ printNotebooks.files }}개</li>
              <li>여러 학생이 포함된 작업: {{ printNotebooks.sharedJobs }}건 · 다른 학생 제작 복사본: {{ printNotebooks.otherStudentCopies }}건</li>
            </ul>
            <p class="subtext">제작 복사본 수는 작업별 합계이므로 같은 학생이 여러 번 포함될 수 있습니다.</p>
            <el-alert v-if="printNotebooks.jobs > 0" type="warning" :closable="false" class="section-gap" data-test="print-notebook-shared-warning">
              대상 학생이 포함된 제작 작업과 ZIP 전체를 파기합니다. 함께 담긴 다른 학생의 제작 복사본도 삭제됩니다.
              다른 학생의 원래 성적·학습 기록과 무관한 제작 작업은 보존하며, 오답노트는 다시 제작할 수 있습니다.
              서버 ZIP 삭제에 실패하면 정리 대기로 남아 별도 확인·재시도가 필요합니다.
            </el-alert>
          </div>
          <el-alert v-else type="error" :closable="false" class="section-gap" data-test="print-notebook-impact-error">
            HWPX 파기 영향을 확인할 수 없어 파기를 진행할 수 없습니다. 화면을 새로고침한 뒤 파기 영향을 다시 확인하세요. 계속되면 서버 버전을 확인해주세요.
          </el-alert>
          <el-alert type="warning" :closable="false" class="section-gap">
            학습 기록·동의 증빙·보호자 연결을 포함한 학생 개인정보를 삭제하며 복구할 수 없습니다. 보호자의 학생 접근도 해제됩니다.
            {{ preview.accountWillBeDeleted ? '학생 로그인 계정도 삭제합니다.' : preview.accountRetentionReason || '다른 역할의 계정과 정보는 이 작업으로 삭제하지 않습니다.' }}
            보호자 계정 자체는 삭제하지 않습니다.
          </el-alert>
          <el-alert v-if="preview.kakaoUnlinkRequired" type="warning" :closable="false" class="section-gap" data-test="kakao-unlink-notice">
            서비스 DB 삭제 후 카카오 연결 해제 대기 작업으로 등록됩니다. 관리자가 학생 관리의 '카카오 해제 대기'에서 별도로 실행해야 하며, 카카오 연결 해제는 외부 요청이 성공하기 전까지 완료되지 않습니다.
          </el-alert>
          <template v-if="preview.eligible">
            <el-checkbox
              v-if="printNotebooks && printNotebooks.jobs > 0"
              v-model="printNotebookAcknowledged" :disabled="busy" class="privacy-confirmation" data-test="print-notebook-acknowledged"
            >작업·ZIP 전체와 함께 담긴 다른 학생의 제작 복사본까지 파기됨을 확인했습니다.</el-checkbox>
            <el-checkbox v-model="identityVerified" :disabled="busy" class="privacy-confirmation" data-test="identity-verified">
              대상 학생의 신원과 삭제 요청 또는 보유기간 만료 사실을 확인했습니다.
            </el-checkbox>
            <el-input
              v-model="confirmation" :disabled="busy" data-test="purge-confirmation"
              :placeholder="`영구 삭제 확인을 위해 학생 ID ${selectedStudent.id} 입력`"
              aria-label="영구 삭제 확인 학생 ID" class="section-gap"
            />
          </template>
        </template>
      </section>
    </template>

    <section class="privacy-section" data-test="print-notebook-files">
      <div class="status-row">
        <h4>서버 ZIP 정리 대기</h4>
        <el-button :disabled="busy" :loading="filesLoading" size="small" data-test="refresh-print-notebook-files" @click="loadFiles">새로고침</el-button>
      </div>
      <p class="subtext">현재 학원의 파일 정리 대기입니다. 학생 정보가 이미 파기되어도 여기서 확인·재시도할 수 있습니다.</p>
      <el-alert v-if="filesError" type="error" :closable="false" data-test="print-notebook-files-error">{{ filesError }}</el-alert>
      <el-alert v-if="filesNotice" type="warning" :closable="false" class="section-gap" data-test="print-notebook-files-notice">{{ filesNotice }}</el-alert>
      <div v-loading="filesLoading">
        <p v-if="!filesLoading && !filesError && !files.length" class="subtext" data-test="no-print-notebook-files">등록된 정리 대기가 없습니다.</p>
        <div v-for="file in files" :key="file.id" class="file-row" :data-test="`print-notebook-file-${file.id}`">
          <div>
            <strong>정리 작업 #{{ file.id }}</strong>
            <div class="subtext">등록 {{ dateLabel(file.createdAt) }} · 시도 {{ file.attempts }}회 · {{ fileFailureLabel(file.lastFailure) }}</div>
          </div>
          <div class="confirmation-row">
            <el-input
              v-model="fileConfirmations[file.id]" :disabled="busy || Boolean(filesError)"
              :data-test="`print-notebook-file-confirmation-${file.id}`"
              :placeholder="`정리 작업 ID ${file.id} 입력`" :aria-label="`서버 ZIP 정리 재시도 확인 작업 ID ${file.id}`"
            />
            <el-button
              type="danger" :disabled="busy || Boolean(filesError) || fileConfirmations[file.id] !== String(file.id)"
              :loading="retryingFileId === file.id" :data-test="`retry-print-notebook-file-${file.id}`" @click="retryFile(file)"
            >정리 재시도</el-button>
          </div>
        </div>
      </div>
    </section>
    <el-alert type="warning" :closable="false" class="section-gap" data-test="external-file-notice">
      서버 파기는 이미 다운로드한 파일, 워커 PC에 남은 파일, 출력물과 백업을 원격 삭제하지 않습니다. 관리자가 별도로 확인하고 정리해야 합니다.
    </el-alert>

    <template #footer>
      <el-button :disabled="busy" data-test="close-privacy" @click="dialogVisible = false">닫기</el-button>
      <el-button
        v-if="preview?.eligible" type="danger" :disabled="!canPurge" :loading="processing"
        data-test="purge-privacy" @click="executePurge"
      >개인정보 영구 파기</el-button>
    </template>
  </el-dialog>
</template>

<style scoped>
.privacy-section { margin-top: 18px; padding-top: 14px; border-top: 1px solid var(--el-border-color-lighter); }
.status-row, .confirmation-row, .expired-row { display: flex; align-items: center; gap: 10px; }
.status-row, .expired-row { justify-content: space-between; }
.expired-row { padding: 10px 0; border-bottom: 1px solid var(--el-border-color-lighter); }
.file-row { padding: 12px 0; border-bottom: 1px solid var(--el-border-color-lighter); }
.file-row .confirmation-row { flex-wrap: wrap; }
.file-row .el-input { flex: 1; min-width: 160px; }
.privacy-confirmation { height: auto; margin-top: 12px; align-items: flex-start; white-space: normal; }
.privacy-confirmation :deep(.el-checkbox__label) { white-space: normal; line-height: 1.6; }
.privacy-confirmation :deep(.el-checkbox__input) { margin-top: 4px; }
.subtext { margin: 6px 0 10px; color: var(--el-text-color-secondary); font-size: 12px; line-height: 1.6; }
.section-gap { margin-top: 12px; }
.impact-list { margin: 12px 0; padding-left: 20px; line-height: 1.8; font-size: 13px; }
h4 { margin: 0; }
</style>
