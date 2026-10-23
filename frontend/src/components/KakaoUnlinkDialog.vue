<script setup lang="ts">
import { computed, onBeforeUnmount, ref, watch } from 'vue'
import { ElMessage } from 'element-plus'
import { kakaoUnlinkAPI, operatorGuardianPrivacyAPI, type KakaoUnlinkJob } from '@/api/client'

const props = defineProps<{ visible: boolean; operator?: boolean }>()
const unlinkAPI = computed(() => props.operator ? operatorGuardianPrivacyAPI : kakaoUnlinkAPI)
const emit = defineEmits<{ 'update:visible': [value: boolean] }>()
const jobs = ref<KakaoUnlinkJob[]>([])
const loading = ref(false)
const retrying = ref(false)
const errorMessage = ref('')
const selectedJobId = ref<number | null>(null)
const confirmation = ref('')
let revision = 0
const busy = computed(() => loading.value || retrying.value)
const dialogVisible = computed({
  get: () => props.visible,
  set: value => { if (!busy.value) emit('update:visible', value) },
})
const canRetry = computed(() => !busy.value && selectedJobId.value !== null
  && confirmation.value === String(selectedJobId.value)
  && jobs.value.some(job => job.id === selectedJobId.value))

function failureLabel(code: string | null) {
  if (!code) return '아직 실행하지 않았습니다.'
  if (code === 'NOT_CONFIGURED') return '서버의 카카오 연결 해제 설정과 어드민 키를 확인해야 합니다.'
  if (code === 'LIVE_IDENTITY') return '현재 사용하는 계정 연결이 있어 해제하지 않았습니다. 관리자 확인이 필요합니다.'
  return '카카오 연결 해제를 완료하지 못했습니다. 서버 설정과 연결 상태를 확인 후 재시도해 주세요.'
}

async function loadJobs(keepError = false) {
  if (busy.value || !props.visible) return
  const requestRevision = ++revision
  loading.value = true
  if (!keepError) errorMessage.value = ''
  try {
    const { data } = await unlinkAPI.value.getJobs()
    if (revision !== requestRevision || !props.visible) return
    jobs.value = data
    if (!data.some(job => job.id === selectedJobId.value)) {
      selectedJobId.value = null
      confirmation.value = ''
    }
  } catch {
    if (revision === requestRevision && props.visible) errorMessage.value = '카카오 연결 해제 대기 목록을 불러오지 못했습니다.'
  } finally {
    if (revision === requestRevision) loading.value = false
  }
}

function selectJob(id: number) {
  if (busy.value) return
  selectedJobId.value = id
  confirmation.value = ''
  errorMessage.value = ''
}

async function retry() {
  if (!canRetry.value || selectedJobId.value === null) return
  const jobId = selectedJobId.value
  const requestRevision = ++revision
  retrying.value = true
  errorMessage.value = ''
  try {
    const { data } = await unlinkAPI.value.retry(jobId, jobId)
    if (revision !== requestRevision || !props.visible) return
    if (data.jobId !== jobId) {
      errorMessage.value = '요청한 작업과 응답이 다릅니다. 목록을 다시 확인해 주세요.'
      return
    }
    if (data.completed) {
      jobs.value = jobs.value.filter(job => job.id !== jobId)
      selectedJobId.value = null
      ElMessage.success('카카오 연결 해제가 완료되었습니다.')
    } else {
      errorMessage.value = failureLabel(data.lastFailure || 'REMOTE_FAILURE')
      const job = jobs.value.find(item => item.id === jobId)
      if (job) job.lastFailure = data.lastFailure || 'REMOTE_FAILURE'
    }
    confirmation.value = ''
  } catch {
    if (revision === requestRevision && props.visible) {
      errorMessage.value = '카카오 연결 해제를 완료하지 못했습니다. 목록과 서버 상태를 확인 후 다시 시도해 주세요.'
      confirmation.value = ''
    }
  } finally {
    if (revision === requestRevision) {
      retrying.value = false
      // Refresh both successes and failures; attempt counts are server-owned.
      await loadJobs(Boolean(errorMessage.value))
    }
  }
}

watch(() => [props.visible, props.operator] as const, ([visible]) => {
  revision++
  jobs.value = []
  selectedJobId.value = null
  confirmation.value = ''
  errorMessage.value = ''
  loading.value = false
  retrying.value = false
  if (visible) void loadJobs()
}, { immediate: true })
onBeforeUnmount(() => { revision++ })
</script>

<template>
  <el-dialog v-model="dialogVisible" title="카카오 연결 해제 대기" width="560px"
    :show-close="!busy" :close-on-click-modal="!busy" :close-on-press-escape="!busy">
    <p class="subtext">서비스 DB에서 삭제된 계정의 카카오 연결만 별도로 해제합니다. 자동 실행하지 않으며 카카오 응답이 성공해야 완료됩니다.</p>
    <el-alert v-if="errorMessage" type="error" :closable="false" data-test="unlink-error">{{ errorMessage }}</el-alert>
    <div v-loading="loading" class="jobs">
      <p v-if="!loading && !jobs.length" data-test="unlink-empty">대기 중인 작업이 없습니다.</p>
      <section v-for="job in jobs" :key="job.id" class="job" :data-test="`unlink-job-${job.id}`">
        <div class="job-heading"><strong>작업 #{{ job.id }}</strong>
          <el-button link :disabled="busy" :data-test="`select-unlink-${job.id}`" @click="selectJob(job.id)">실행 확인</el-button>
        </div>
        <p class="subtext">등록 {{ new Date(job.createdAt).toLocaleString('ko-KR') }} · 실행 {{ job.attempts }}회</p>
        <p class="subtext">{{ failureLabel(job.lastFailure) }}</p>
        <template v-if="selectedJobId === job.id">
          <p class="subtext">외부 카카오 연결을 해제하려면 작업 ID {{ job.id }}를 정확히 입력하세요.</p>
          <div class="confirmation-row">
            <el-input v-model="confirmation" :disabled="busy" data-test="unlink-confirmation" aria-label="카카오 연결 해제 확인 작업 ID" :placeholder="`작업 ID ${job.id}`" />
            <el-button type="warning" :disabled="!canRetry" :loading="retrying" data-test="retry-unlink" @click="retry">카카오 연결 해제</el-button>
          </div>
        </template>
      </section>
    </div>
    <template #footer>
      <el-button :disabled="busy" data-test="refresh-unlinks" @click="loadJobs()">새로고침</el-button>
      <el-button :disabled="busy" data-test="close-unlinks" @click="dialogVisible = false">닫기</el-button>
    </template>
  </el-dialog>
</template>

<style scoped>
.subtext { margin: 8px 0; color: var(--el-text-color-secondary); font-size: 13px; line-height: 1.6; }
.jobs { min-height: 70px; max-height: 55vh; overflow-y: auto; }
.job { padding: 14px 0; border-bottom: 1px solid var(--el-border-color-lighter); }
.job-heading, .confirmation-row { display: flex; align-items: center; justify-content: space-between; gap: 12px; }
@media (max-width: 480px) { .confirmation-row { flex-direction: column; align-items: stretch; } .confirmation-row :deep(.el-button) { margin-left: 0; } }
</style>
