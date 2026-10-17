<script setup lang="ts">
import { computed, onBeforeUnmount, ref, watch } from 'vue'
import { ElMessage } from 'element-plus'
import { studentPrivacyAPI, type Student, type StudentPrivacyPreview, type StudentPrivacyReason } from '@/api/client'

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
const confirmation = ref('')
const lifecycleAction = ref<'withdraw' | 'restore' | null>(null)
const lifecycleConfirmation = ref('')
let revision = 0

const busy = computed(() => listing.value || previewing.value || processing.value)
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
  confirmation.value === String(selectedStudent.value?.id) && !busy.value,
))
const canChangeLifecycle = computed(() => Boolean(
  selectedStudent.value?.id && lifecycleAction.value &&
  lifecycleConfirmation.value === String(selectedStudent.value.id) && !busy.value &&
  (lifecycleAction.value === 'restore' || ongoingEnrollments.value.length === 0),
))
const visibleImpacts = computed(() => preview.value?.impacts.filter(impact => impact.count > 0) ?? [])

const clearPreview = () => {
  revision++
  previewing.value = false
  preview.value = null
  identityVerified.value = false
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
  const message = (error as { response?: { data?: { message?: string } } })?.response?.data?.message || fallback
  errorMessage.value = message
  ElMessage.error(message)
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
  listing.value = false
  selectStudent(student)
  if (visible && !student) loadExpired()
}, { immediate: true })
watch(reason, clearPreview, { flush: 'sync' })
onBeforeUnmount(() => { revision++ })

const createPreview = async () => {
  if (!canPreview.value || !selectedStudent.value?.id || !reason.value) return
  const studentId = selectedStudent.value.id
  const selectedReason = reason.value
  const requestRevision = ++revision
  previewing.value = true
  preview.value = null
  identityVerified.value = false
  confirmation.value = ''
  errorMessage.value = ''
  try {
    const response = await studentPrivacyAPI.preview(studentId, { reason: selectedReason })
    if (revision !== requestRevision || !props.visible) return
    if (response.data.studentId !== studentId || response.data.reason !== selectedReason) {
      showError(null, '확인한 학생과 파기 대상이 다릅니다. 다시 확인해주세요.')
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
  if (!canPurge.value || !preview.value) return
  const studentId = preview.value.studentId
  const selectedReason = preview.value.reason
  const requestRevision = ++revision
  processing.value = true
  errorMessage.value = ''
  try {
    const { data } = await studentPrivacyAPI.purge(studentId, {
      reason: selectedReason,
      identityVerified: true,
      confirmationStudentId: studentId,
    })
    emit('updated')
    if (revision !== requestRevision || !props.visible) return
    if (data.kakaoUnlinkRequests > 0) {
      ElMessage.warning(`서비스 DB의 학생 정보를 삭제했습니다. 카카오 연결 해제 ${data.kakaoUnlinkRequests}건은 대기 중입니다. 학생 관리의 '카카오 해제 대기'에서 별도로 실행해 주세요.`)
    } else {
      ElMessage.success('학생 개인정보를 파기했습니다.')
    }
    expiredStudents.value = expiredStudents.value.filter(student => student.id !== studentId)
    selectStudent(null)
    if (props.student) emit('update:visible', false)
  } catch (error) {
    if (revision === requestRevision && props.visible) {
      preview.value = null
      identityVerified.value = false
      confirmation.value = ''
      showError(error, '학생 개인정보를 파기하지 못했습니다. 영향을 다시 확인해주세요.')
    }
  } finally {
    processing.value = false
  }
}

const dateLabel = (value?: string) => value ? new Date(value).toLocaleDateString('ko-KR') : '기록 없음'
</script>

<template>
  <el-dialog
    v-model="dialogVisible"
    :title="selectedStudent ? '학생 개인정보 관리' : '보유기간 만료 대상'"
    width="min(620px, 94vw)"
    :close-on-click-modal="!busy"
    :close-on-press-escape="!busy"
    :show-close="!busy"
    destroy-on-close
  >
    <el-alert v-if="errorMessage" type="error" :closable="false" class="section-gap" data-test="privacy-error">
      {{ errorMessage }}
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
          <el-alert type="warning" :closable="false" class="section-gap">
            학습 기록·동의 증빙·보호자 연결을 포함한 학생 개인정보를 삭제하며 복구할 수 없습니다. 보호자의 학생 접근도 해제됩니다.
            {{ preview.accountWillBeDeleted ? '학생 로그인 계정도 삭제합니다.' : preview.accountRetentionReason || '다른 역할의 계정과 정보는 이 작업으로 삭제하지 않습니다.' }}
            보호자 계정 자체는 삭제하지 않습니다.
          </el-alert>
          <el-alert v-if="preview.kakaoUnlinkRequired" type="warning" :closable="false" class="section-gap" data-test="kakao-unlink-notice">
            서비스 DB 삭제 후 카카오 연결 해제 대기 작업으로 등록됩니다. 관리자가 학생 관리의 '카카오 해제 대기'에서 별도로 실행해야 하며, 카카오 연결 해제는 외부 요청이 성공하기 전까지 완료되지 않습니다.
          </el-alert>
          <template v-if="preview.eligible">
            <el-checkbox v-model="identityVerified" :disabled="busy" data-test="identity-verified">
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
.subtext { margin: 6px 0 10px; color: var(--el-text-color-secondary); font-size: 12px; line-height: 1.6; }
.section-gap { margin-top: 12px; }
.impact-list { margin: 12px 0; padding-left: 20px; line-height: 1.8; font-size: 13px; }
h4 { margin: 0; }
</style>
