<script setup lang="ts">
import { computed, onBeforeUnmount, ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import { useAuthStore } from '@/stores/auth'
import { smsAPI, smsError, smsStatusLabel, type SmsAccount, type SmsBalance, type SmsBatch } from '@/api/sms'

const props = defineProps<{ visible: boolean; studentIds: number[]; assistantClassId?: number; direct?: boolean; initialBatch?: SmsBatch | null }>()
const emit = defineEmits<{ (e: 'update:visible', value: boolean): void; (e: 'sent'): void }>()
const auth = useAuthStore()
const router = useRouter()
const account = ref<SmsAccount | null>(null)
const balance = ref<SmsBalance | null>(null)
const message = ref('')
const isDirect = computed(() => props.direct || props.initialBatch?.purpose === 'DIRECT')
const phoneInput = ref('')
const phoneRows = computed(() => phoneInput.value.split(/[,;\r\n\t]+/).map(v => v.trim()).filter(Boolean))
const phones = computed(() => Array.from(new Set(phoneRows.value.map(phone =>
  phone.replace(/[\s()-]/g, '').replace(/^\+82/, '0')
))))
const phoneIssue = computed(() => {
  if (phoneRows.value.length > 500) return '한 번에 최대 500개까지 입력해 주세요.'
  if (phones.value.some(phone => !/^(010\d{8}|01[16789]\d{7,8})$/.test(phone))) {
    return '국내 휴대폰 번호를 한 줄에 하나씩 입력하거나 쉼표로 구분해 주세요.'
  }
  return ''
})
const draft = ref<SmsBatch | null>(null)
const busy = ref(false)
const error = ref('')
const needsStatusCheck = ref(false)
let generation = 0
let requestId = ''
let inputKey = ''
let initialBatchId: number | undefined
const usingOwner = computed(() => auth.isAssistant && props.assistantClassId != null)
const accountReady = computed(() => usingOwner.value
  ? !isDirect.value && props.assistantClassId != null
  : account.value?.available && account.value.connected)
const canPreview = computed(() => accountReady.value && message.value.trim().length > 0 &&
  (isDirect.value ? phones.value.length > 0 && !phoneIssue.value : props.studentIds.length > 0 && props.studentIds.length <= 500))
// Keep the full, locally typed numbers only for the current preview. History stays masked.
const displayedRecipients = computed(() => {
  const current = draft.value
  if (!current) return []
  if (current.purpose !== 'DIRECT' || current.status !== 'DRAFT' || !phoneInput.value) return current.recipients
  return current.recipients.map((recipient, i) => ({ ...recipient, phone: phones.value[i] ?? recipient.phone }))
})
const estimatedCost = computed(() => {
  if (!draft.value || draft.value.status !== 'DRAFT') return null
  if (draft.value.billing) return draft.value.billing.estimatedCost.toLocaleString('ko-KR')
  if (!balance.value) return null
  const price = draft.value.messageType === 'SMS' ? balance.value.smsPrice : balance.value.lmsPrice
  return (price * draft.value.recipients.length).toLocaleString('ko-KR')
})
const canSend = computed(() =>
  draft.value?.status === 'DRAFT' && draft.value.recipients.length > 0 && !needsStatusCheck.value &&
  accountReady.value && !draft.value.testMode &&
  (usingOwner.value ? draft.value.assistantClassId === props.assistantClassId && !!draft.value.billing
    : draft.value.assistantClassId == null)
)

function reset() {
  generation++
  account.value = null
  balance.value = null
  phoneInput.value = ''
  message.value = props.initialBatch?.recipients[0]?.text ?? ''
  draft.value = props.initialBatch ?? null
  error.value = ''
  busy.value = false
  needsStatusCheck.value = false
  requestId = ''
}

async function load() {
  const key = isDirect.value ? 'direct' : [props.assistantClassId, ...props.studentIds].join(',')
  if (key !== inputKey || initialBatchId !== props.initialBatch?.id || !needsStatusCheck.value) {
    reset()
    inputKey = key
    initialBatchId = props.initialBatch?.id
  }
  if (usingOwner.value) return
  const run = generation
  busy.value = true
  try {
    const response = await smsAPI.getAccount()
    if (run !== generation) return
    account.value = response.data
    if (response.data.available && response.data.connected) {
      await loadBalance(run)
    }
  } catch (cause) {
    if (run === generation) error.value = smsError(cause, '문자 연결 정보를 불러오지 못했습니다.')
  } finally {
    if (run === generation) busy.value = false
  }
}

async function loadBalance(run: number) {
  try {
    const remaining = await smsAPI.getBalance()
    if (run === generation) balance.value = remaining.data
  } catch (cause) {
    if (run !== generation) return
    balance.value = null
    error.value = smsError(cause, '솔라피 잔액과 단가를 확인하지 못했습니다.')
  }
}

async function preview() {
  if (!canPreview.value || busy.value || draft.value) return
  const run = generation
  requestId ||= crypto.randomUUID()
  busy.value = true
  error.value = ''
  try {
    const response = await smsAPI.preview(isDirect.value
      ? { requestId, phones: phones.value, purpose: 'DIRECT', message: message.value }
      : { requestId, studentIds: [...props.studentIds], purpose: 'GENERAL', message: message.value,
          ...(usingOwner.value ? { assistantClassId: props.assistantClassId } : {}) })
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
    if (!usingOwner.value && !response.data.testMode && ['ACCEPTED', 'PARTIAL'].includes(response.data.status)) await loadBalance(run)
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
  phoneInput.value = ''
  requestId = ''
  error.value = ''
}

watch(() => props.visible, visible => { if (visible) void load() }, { immediate: true })
watch([message, phoneInput], () => { if (!draft.value && !busy.value) requestId = '' })
watch(() => [auth.userId, auth.activeAcademyId, auth.activeRole, props.assistantClassId], () => {
  reset()
  inputKey = ''
  emit('update:visible', false)
})
onBeforeUnmount(() => { generation++ })
</script>

<template>
  <el-dialog :model-value="visible" :title="isDirect ? '수신번호 직접 입력' : '대표 보호자 문자'" width="min(840px, 96vw)" :close-on-click-modal="!busy" :close-on-press-escape="!busy" :show-close="!busy" @update:model-value="emit('update:visible', $event)">
    <div v-loading="busy" class="sms-composer">
      <el-alert v-if="error" :title="error" type="error" :closable="false" show-icon data-test="sms-error" />

      <el-alert v-if="account && (!account.connected || !account.available)" :title="account.message || '설정에서 내 솔라피 계정을 먼저 연결해 주세요.'" type="info" :closable="false" />
      <el-button v-if="account?.available && !account.connected" @click="emit('update:visible', false); router.push('/settings')">문자 계정 연결하기</el-button>
      <p v-if="balance">솔라피 잔액 {{ balance.balance.toLocaleString() }}원 · 포인트 {{ balance.point.toLocaleString() }}P · 하루 발송 한도 별도</p>
      <template v-if="!draft">
        <p v-if="usingOwner">반 담당 선생님의 발신번호와 솔라피 잔액을 사용합니다. 미리보기에서 담당 선생님과 예상 차감액을 확인하세요.</p>
        <p v-if="isDirect">입력한 번호에만 보냅니다. 학생 선택 목록은 포함되지 않습니다.</p>
        <p v-else>선택한 학생 {{ studentIds.length }}명 · 학생별로 문자 수신을 켠 대표 보호자 한 명에게만 보냅니다. 같은 번호는 한 번만 발송합니다.</p>
        <el-alert v-if="studentIds.length > 500" title="한 번에 최대 500명을 선택해 주세요." type="warning" :closable="false" />
        <el-form label-position="top">
          <el-form-item v-if="isDirect" label="수신번호" :error="phoneIssue">
            <el-input v-model="phoneInput" type="textarea" :rows="3" :disabled="busy" :maxlength="16000"
              placeholder="010-1234-5678&#10;여러 번호는 줄바꿈이나 쉼표로 구분해 주세요." data-test="sms-phones" />
            <span v-if="!phoneIssue" class="sms-help">최대 500개 · 수신번호 {{ phones.length }}개 · 중복 {{ phoneRows.length - phones.length }}개 제외</span>
          </el-form-item>
          <el-form-item label="문자 내용">
            <el-input v-model="message" type="textarea" :rows="6" :disabled="busy" maxlength="2000"
              :placeholder="isDirect ? '입력한 번호로 보낼 내용을 입력하세요' : '선택한 학생의 대표 보호자에게 공통으로 보낼 내용을 입력하세요'" data-test="sms-message" />
          </el-form-item>
          <p class="sms-help">90바이트를 넘으면 장문(LMS)으로 전환됩니다. 최대 2,000바이트까지 입력할 수 있습니다.</p>
        </el-form>
      </template>
      <template v-else>
        <div class="sms-summary">
          <el-tag>{{ smsStatusLabel[draft.status] }}</el-tag>
          <strong v-if="draft.billing">{{ draft.billing.className }} · {{ draft.billing.ownerName }} 선생님 계정</strong>
          <strong>{{ draft.messageType }} {{ draft.recipients.length }}건</strong>
          <span v-if="estimatedCost !== null">예상 차감액 {{ estimatedCost }}원</span>
          <span>발신번호 {{ draft.sender }}</span>
          <span v-if="!isDirect">제외 {{ draft.skipped.length }}명</span>
          <span v-else-if="phoneRows.length > phones.length">중복 {{ phoneRows.length - phones.length }}개 제외</span>
          <span>내역 #{{ draft.id }}</span>
        </div>
        <el-alert v-if="draft.note" :title="draft.note" type="info" :closable="false" />
        <el-alert v-if="draft.testMode && draft.status === 'DRAFT'" title="이전 미리보기는 발송할 수 없습니다. 새로 미리보기 해주세요." type="warning" :closable="false" />
        <el-alert v-else-if="!draft.recipients.length" title="발송할 대표번호가 없습니다. 아래 제외 사유를 확인해 주세요." type="warning" :closable="false" />
        <el-alert v-else-if="usingOwner && draft.status === 'DRAFT' && !draft.billing && !needsStatusCheck" title="내용 수정 후 다시 미리보기에서 발송 계정을 확인하세요." type="info" :closable="false" />
        <el-alert v-else-if="draft.status === 'DRAFT' && !needsStatusCheck" title="수신자와 내용을 확인해 주세요. 발송 버튼을 누르면 솔라피 포인트와 잔액에서 요금이 차감됩니다." type="info" :closable="false" />
        <el-alert v-else-if="draft.status === 'UNKNOWN' || draft.status === 'SENDING' || needsStatusCheck" title="접수 여부가 확정되지 않았습니다. 새 문자를 만들어 재발송하기 전에 상태와 솔라피 내역을 확인해 주세요." type="warning" :closable="false" />
        <p v-else-if="!draft.testMode" class="sms-help">발송 접수는 수신 완료를 뜻하지 않습니다. 결과 조회로 수신 상태를 확인해 주세요.</p>
        <div v-if="draft.recipients.length" class="sms-text">{{ draft.recipients[0]?.text }}</div>
        <el-table v-if="draft.recipients.length" :data="displayedRecipients" :max-height="280" stripe>
          <el-table-column v-if="!isDirect" prop="studentName" label="학생" width="110" />
          <el-table-column prop="phone" :label="isDirect ? '직접 입력 번호' : '대표 보호자 번호'" min-width="148" />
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
        <el-button v-if="draft?.status === 'DRAFT' && !needsStatusCheck" :disabled="busy" @click="edit">{{ isDirect ? '번호·내용 수정' : '내용 수정' }}</el-button>
        <el-button v-if="draft && !['DRAFT', 'SENDING', 'UNKNOWN'].includes(draft.status) && !needsStatusCheck" :disabled="busy" @click="newMessage">새 문자 작성</el-button>
        <el-button v-if="draft && (needsStatusCheck || draft.status !== 'DRAFT')" :disabled="busy" data-test="sms-status-check" @click="checkStatus()">접수 상태 확인</el-button>
        <el-button v-if="draft?.providerMessageId && !draft.testMode" :disabled="busy" @click="checkStatus(true)">수신 결과 조회</el-button>
        <el-button v-if="!draft" type="primary" :disabled="!canPreview || busy" :loading="busy" data-test="sms-preview" @click="preview">수신자·내용 미리보기</el-button>
        <el-button v-else-if="draft.status === 'DRAFT' && !needsStatusCheck" type="primary" :disabled="!canSend || busy" :loading="busy" data-test="sms-send" @click="send">{{ `${draft.recipients.length}건 발송하기` }}</el-button>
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
