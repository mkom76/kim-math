<script setup lang="ts">
import { computed, onBeforeUnmount, ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import { useAuthStore } from '@/stores/auth'
import { smsAPI, smsError, smsStatusLabel, type SmsAccount, type SmsBalance, type SmsBatch } from '@/api/sms'

const props = defineProps<{ visible: boolean; studentIds: number[]; initialBatch?: SmsBatch | null }>()
const emit = defineEmits<{ (e: 'update:visible', value: boolean): void; (e: 'sent'): void }>()
const auth = useAuthStore()
const router = useRouter()
const account = ref<SmsAccount | null>(null)
const balance = ref<SmsBalance | null>(null)
const message = ref('')
const draft = ref<SmsBatch | null>(null)
const busy = ref(false)
const error = ref('')
const needsStatusCheck = ref(false)
let generation = 0
let requestId = ''
let inputKey = ''
let initialBatchId: number | undefined
const canPreview = computed(() => account.value?.available && account.value.connected && props.studentIds.length > 0 && props.studentIds.length <= 500 && message.value.trim().length > 0)
const canSend = computed(() =>
  draft.value?.status === 'DRAFT' && draft.value.recipients.length > 0 && !needsStatusCheck.value &&
  account.value?.connected && account.value.available && draft.value.testMode === account.value.testMode
)

function reset() {
  generation++
  account.value = null
  balance.value = null
  message.value = props.initialBatch?.recipients[0]?.text ?? ''
  draft.value = props.initialBatch ?? null
  error.value = ''
  busy.value = false
  needsStatusCheck.value = false
  requestId = ''
}

async function load() {
  const key = props.studentIds.join(',')
  if (key !== inputKey || initialBatchId !== props.initialBatch?.id || !needsStatusCheck.value) {
    reset()
    inputKey = key
    initialBatchId = props.initialBatch?.id
  }
  const run = generation
  busy.value = true
  try {
    const response = await smsAPI.getAccount()
    if (run !== generation) return
    account.value = response.data
    if (response.data.available && response.data.connected) {
      try {
        const remaining = await smsAPI.getBalance()
        if (run === generation) balance.value = remaining.data
      } catch (cause) {
        if (run === generation) error.value = smsError(cause, '잔여 발송 건수를 조회하지 못했습니다.')
      }
    }
  } catch (cause) {
    if (run === generation) error.value = smsError(cause, '문자 연결 정보를 불러오지 못했습니다.')
  } finally {
    if (run === generation) busy.value = false
  }
}

async function preview() {
  if (!canPreview.value || busy.value || draft.value) return
  const run = generation
  requestId ||= crypto.randomUUID()
  busy.value = true
  error.value = ''
  try {
    const response = await smsAPI.preview({ requestId, studentIds: [...props.studentIds], purpose: 'GENERAL', message: message.value })
    if (run === generation) draft.value = response.data
  } catch (cause) {
    if (run === generation) error.value = smsError(cause, '미리보기를 불러오지 못했습니다. 다시 누르면 같은 요청을 확인합니다.')
  } finally {
    if (run === generation) busy.value = false
  }
}

async function send() {
  if (!canSend.value || busy.value || !draft.value) return
  const run = generation
  const id = draft.value.id
  busy.value = true
  error.value = ''
  try {
    const response = await smsAPI.send(id)
    if (run !== generation) return
    draft.value = response.data
    emit('sent')
  } catch (cause) {
    if (run !== generation) return
    // A validation conflict occurs before dispatch. A lost response needs a status check.
    needsStatusCheck.value = (cause as { response?: { status?: number } })?.response?.status !== 409
    error.value = smsError(cause, '발송 응답을 확인하지 못했습니다. 중복 발송을 막기 위해 먼저 상태를 확인해 주세요.')
  } finally {
    if (run === generation) busy.value = false
  }
}

async function checkStatus(refresh = false) {
  if (!draft.value || busy.value) return
  const run = generation
  const id = draft.value.id
  busy.value = true
  error.value = ''
  try {
    const response = await (refresh ? smsAPI.refresh(id) : smsAPI.getBatch(id))
    if (run !== generation) return
    draft.value = response.data
    needsStatusCheck.value = false
  } catch (cause) {
    if (run === generation) error.value = smsError(cause, '상태를 확인하지 못했습니다. 이 발송 내역을 유지하고 다시 확인해 주세요.')
  } finally {
    if (run === generation) busy.value = false
  }
}

function edit() {
  if (busy.value || draft.value?.status !== 'DRAFT' || needsStatusCheck.value) return
  draft.value = null
  requestId = ''
  error.value = ''
}

function newMessage() {
  if (busy.value || !draft.value || ['UNKNOWN', 'SENDING', 'DRAFT'].includes(draft.value.status) || needsStatusCheck.value) return
  draft.value = null
  message.value = ''
  requestId = ''
  error.value = ''
}

watch(() => props.visible, visible => { if (visible) void load() }, { immediate: true })
watch(message, () => { if (!draft.value && !busy.value) requestId = '' })
watch(() => [auth.userId, auth.activeAcademyId], () => {
  reset()
  inputKey = ''
  emit('update:visible', false)
})
onBeforeUnmount(() => { generation++ })
</script>

<template>
  <el-dialog :model-value="visible" title="대표 보호자 문자" width="min(840px, 96vw)" :close-on-click-modal="!busy" :close-on-press-escape="!busy" :show-close="!busy" @update:model-value="emit('update:visible', $event)">
    <div v-loading="busy" class="sms-composer">
      <el-alert v-if="error" :title="error" type="error" :closable="false" show-icon data-test="sms-error" />
      <el-alert v-if="account?.testMode || draft?.testMode" title="테스트 모드입니다. 알리고에 번호와 내용을 전송하지만 실제 문자는 발송되지 않습니다." type="warning" :closable="false" show-icon />
      <el-alert v-if="account && (!account.connected || !account.available)" :title="account.message || '설정에서 내 알리고 계정을 먼저 연결해 주세요.'" type="info" :closable="false" />
      <el-button v-if="account?.available && !account.connected" @click="emit('update:visible', false); router.push('/settings')">문자 계정 연결하기</el-button>
      <p v-if="balance">내 계정 잔여 건수 · SMS {{ balance.smsRemaining.toLocaleString() }}건 / LMS {{ balance.lmsRemaining.toLocaleString() }}건</p>
      <template v-if="!draft">
        <p>선택한 학생 {{ studentIds.length }}명 · 문자 수신을 켠 대표 보호자에게만 보냅니다. 같은 번호는 한 번만 발송합니다.</p>
        <el-alert v-if="studentIds.length > 500" title="한 번에 최대 500명을 선택해 주세요." type="warning" :closable="false" />
        <el-form label-position="top">
          <el-form-item label="공지 내용">
            <el-input v-model="message" type="textarea" :rows="6" :disabled="busy" maxlength="2000"
              placeholder="선택한 학생의 대표 보호자에게 공통으로 보낼 내용을 입력하세요" data-test="sms-message" />
          </el-form-item>
          <p class="sms-help">90바이트를 넘으면 장문(LMS)으로 전환됩니다. 최대 2,000바이트까지 입력할 수 있습니다.</p>
        </el-form>
      </template>
      <template v-else>
        <div class="sms-summary">
          <el-tag>{{ smsStatusLabel[draft.status] }}</el-tag>
          <strong>{{ draft.messageType }} {{ draft.recipients.length }}건</strong>
          <span>발신번호 {{ draft.sender }}</span>
          <span>제외 {{ draft.skipped.length }}명</span>
          <span>내역 #{{ draft.id }}</span>
        </div>
        <el-alert v-if="draft.note" :title="draft.note" type="info" :closable="false" />
        <el-alert v-if="account && draft.testMode !== account.testMode && draft.status === 'DRAFT'" title="발송 모드가 변경됐습니다. 내용을 수정하고 다시 미리보기 해주세요." type="warning" :closable="false" />
        <el-alert v-else-if="!draft.recipients.length" title="발송할 대표번호가 없습니다. 아래 제외 사유를 확인해 주세요." type="warning" :closable="false" />
        <el-alert v-else-if="draft.status === 'DRAFT' && !needsStatusCheck" :title="draft.testMode ? '수신자와 내용을 확인한 뒤 테스트 요청을 눌러 주세요. 실제 문자는 발송되지 않습니다.' : '수신자와 내용을 확인한 뒤 아래 발송 버튼을 누르면 내 알리고 잔액에서 차감됩니다.'" type="info" :closable="false" />
        <el-alert v-else-if="draft.status === 'UNKNOWN' || draft.status === 'SENDING' || needsStatusCheck" title="접수 여부가 확정되지 않았습니다. 새 문자를 만들어 재발송하기 전에 상태와 알리고 내역을 확인해 주세요." type="warning" :closable="false" />
        <p v-else-if="!draft.testMode" class="sms-help">발송 접수는 수신 완료를 뜻하지 않습니다. 결과 조회로 수신 상태를 확인해 주세요.</p>
        <div v-if="draft.recipients.length" class="sms-text">{{ draft.recipients[0]?.text }}</div>
        <el-table v-if="draft.recipients.length" :data="draft.recipients" :max-height="280" stripe>
          <el-table-column prop="studentName" label="학생" width="110" />
          <el-table-column prop="phone" label="대표번호" min-width="148" />
          <el-table-column v-if="draft.status !== 'DRAFT'" prop="deliveryState" label="수신 상태" width="130" />
        </el-table>
        <div v-if="draft.skipped.length" class="sms-skipped">
          <strong>발송 제외</strong>
          <ul><li v-for="(item, index) in draft.skipped" :key="`${item.studentId}-${index}`">{{ item.studentName }}: {{ item.reason }}</li></ul>
        </div>
      </template>
    </div>
    <template #footer>
      <div class="sms-footer">
        <el-button :disabled="busy" @click="emit('update:visible', false)">닫기</el-button>
        <el-button v-if="draft?.status === 'DRAFT' && !needsStatusCheck" :disabled="busy" @click="edit">내용 수정</el-button>
        <el-button v-if="draft && !['DRAFT', 'SENDING', 'UNKNOWN'].includes(draft.status) && !needsStatusCheck" :disabled="busy" @click="newMessage">새 문자 작성</el-button>
        <el-button v-if="draft && (needsStatusCheck || draft.status !== 'DRAFT')" :disabled="busy" data-test="sms-status-check" @click="checkStatus()">접수 상태 확인</el-button>
        <el-button v-if="draft?.providerMessageId && !draft.testMode" :disabled="busy" @click="checkStatus(true)">수신 결과 조회</el-button>
        <el-button v-if="!draft" type="primary" :disabled="!canPreview || busy" :loading="busy" data-test="sms-preview" @click="preview">수신자·내용 미리보기</el-button>
        <el-button v-else-if="draft.status === 'DRAFT' && !needsStatusCheck" type="primary" :disabled="!canSend || busy" :loading="busy" data-test="sms-send" @click="send">{{ draft.testMode ? '테스트 요청' : `${draft.recipients.length}건 발송하기` }}</el-button>
      </div>
    </template>
  </el-dialog>
</template>

<style scoped>
.sms-composer .el-alert { margin-bottom: 14px; }
.sms-summary, .sms-footer { display: flex; align-items: center; gap: 12px; flex-wrap: wrap; }
.sms-summary { margin-bottom: 16px; }
.sms-footer { justify-content: flex-end; }
.sms-text {
  white-space: pre-wrap;
  overflow-wrap: anywhere;
  padding: 14px;
  border-radius: 8px;
  background: var(--el-fill-color-light);
  margin-bottom: 12px;
  max-height: 180px;
  overflow: auto;
}
.sms-skipped { margin-top: 16px; color: var(--el-text-color-secondary); }
.sms-skipped ul { padding-left: 20px; max-height: 160px; overflow: auto; }
.sms-help { color: var(--el-text-color-secondary); font-size: 13px; }
</style>
