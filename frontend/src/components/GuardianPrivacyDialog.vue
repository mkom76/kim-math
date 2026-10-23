<script setup lang="ts">
import { computed, onBeforeUnmount, ref, watch } from 'vue'
import { ElMessage } from 'element-plus'
import {
  guardianAccountAPI, operatorGuardianPrivacyAPI,
  type GuardianAccountStatus, type GuardianPrivacyPreview, type GuardianPrivacyRequest,
  type GuardianPrivacyResult,
} from '@/api/client'

const props = defineProps<{ visible: boolean; account: GuardianAccountStatus | null; operator?: boolean }>()
const emit = defineEmits<{
  'update:visible': [visible: boolean]
  completed: [result: GuardianPrivacyResult]
}>()
const preview = ref<GuardianPrivacyPreview | null>(null)
const previewing = ref(false)
const processing = ref(false)
const error = ref('')
const accountConfirmation = ref('')
const lifecycleConfirmation = ref('')
const confirmed = ref(false)
let revision = 0
const busy = computed(() => previewing.value || processing.value)
const visible = computed({ get: () => props.visible, set: value => { if (!busy.value) emit('update:visible', value) } })
const reason = computed(() => props.operator ? 'RETENTION_EXPIRED' as const : 'USER_REQUEST' as const)
const canExecute = computed(() => !busy.value && preview.value?.eligible && confirmed.value
  && preview.value.accountId === props.account?.accountId
  && preview.value.lifecycleId === props.account?.lifecycleId
  && accountConfirmation.value === String(preview.value.accountId)
  && lifecycleConfirmation.value === String(preview.value.lifecycleId))

function reset() {
  revision++
  preview.value = null
  previewing.value = false
  processing.value = false
  error.value = ''
  accountConfirmation.value = ''
  lifecycleConfirmation.value = ''
  confirmed.value = false
}
watch(() => [props.visible, props.account?.accountId, props.account?.lifecycleId, props.operator], reset)
onBeforeUnmount(() => { revision++ })

function request(confirmation: boolean): GuardianPrivacyRequest {
  return {
    reason: reason.value, identityVerified: false,
    confirmationAccountId: props.account!.accountId,
    confirmationLifecycleId: props.account!.lifecycleId, confirmed: confirmation,
  }
}

async function review() {
  if (busy.value || !props.account) return
  const account = props.account
  const current = ++revision
  previewing.value = true
  preview.value = null
  error.value = ''
  confirmed.value = false
  accountConfirmation.value = ''
  lifecycleConfirmation.value = ''
  try {
    const { data } = props.operator
      ? await operatorGuardianPrivacyAPI.preview(account.accountId, request(false))
      : await guardianAccountAPI.preview(request(false))
    if (current !== revision || !props.visible) return
    if (data.accountId !== account.accountId || data.lifecycleId !== account.lifecycleId || data.reason !== reason.value) {
      error.value = '확인한 계정과 응답이 다릅니다. 계정 상태를 다시 확인해 주세요.'
      return
    }
    preview.value = data
  } catch {
    if (current === revision) error.value = '삭제 영향을 확인하지 못했습니다. 다시 시도해 주세요.'
  } finally {
    if (current === revision) previewing.value = false
  }
}

async function execute() {
  if (!canExecute.value || !props.account) return
  const account = props.account
  const current = ++revision
  processing.value = true
  error.value = ''
  try {
    const { data } = props.operator
      ? await operatorGuardianPrivacyAPI.purge(account.accountId, request(true))
      : await guardianAccountAPI.withdraw(request(true))
    if (current !== revision || !props.visible) return
    if (data.accountId !== account.accountId || data.lifecycleId !== account.lifecycleId) {
      preview.value = null
      error.value = '처리 결과를 확인하지 못했습니다. 재실행하지 말고 계정 상태를 다시 확인해 주세요.'
      return
    }
    if (data.kakaoUnlinkRequests > 0) {
      ElMessage.warning(`보호자 정보를 삭제했습니다. 카카오 연결 해제 ${data.kakaoUnlinkRequests}건은 대기 중이며 운영자가 별도로 처리합니다.`)
    } else {
      ElMessage.success('보호자 정보를 삭제했습니다. 다른 역할의 정보는 유지됩니다.')
    }
    emit('completed', data)
    emit('update:visible', false)
  } catch {
    if (current === revision) {
      preview.value = null
      confirmed.value = false
      accountConfirmation.value = ''
      lifecycleConfirmation.value = ''
      error.value = '삭제하지 못했습니다. 현재 상태와 삭제 영향을 다시 확인해 주세요.'
    }
  } finally {
    if (current === revision) processing.value = false
  }
}
</script>

<template>
  <el-dialog v-model="visible" :title="operator ? '보호자 보유기간 만료 파기' : '보호자 회원 탈퇴'"
    width="min(600px, 94vw)" :show-close="!busy" :close-on-click-modal="!busy" :close-on-press-escape="!busy">
    <template v-if="account">
      <p>계정 #{{ account.accountId }} · 보호자 등록 #{{ account.lifecycleId }}</p>
      <p class="subtext">보호자 역할과 동의·학생 연결을 삭제합니다. 학생의 학습 기록이나 같은 계정의 학생·교사 역할은 삭제하지 않습니다. 삭제한 보호자 정보는 복구할 수 없습니다.</p>
      <el-alert v-if="error" type="error" :closable="false" data-test="guardian-privacy-error">{{ error }}</el-alert>
      <el-button :disabled="busy" :loading="previewing" data-test="guardian-review" @click="review">삭제 영향 확인</el-button>
      <template v-if="preview">
        <ul><li v-for="impact in preview.impacts.filter(item => item.count > 0)" :key="impact.key">{{ impact.label }}: {{ impact.count }}건</li></ul>
        <p>{{ preview.accountWillBeDeleted ? '다른 역할이 없는 로그인 계정도 삭제됩니다.' : preview.accountRetentionReason || '다른 역할이 사용하는 로그인 계정은 유지됩니다.' }}</p>
        <el-alert v-if="preview.kakaoUnlinkRequired" type="warning" :closable="false" data-test="guardian-unlink-notice">서비스 DB 삭제 후 카카오 연결 해제 대기에 등록됩니다. 외부 요청이 성공하기 전까지 카카오 연결 해제는 완료되지 않습니다.</el-alert>
        <el-alert v-if="!preview.eligible" type="error" :closable="false">
          <p v-for="blocker in preview.blockers" :key="blocker">{{ blocker }}</p>
          <p v-if="!preview.blockers.length">현재 상태에서는 삭제할 수 없습니다.</p>
        </el-alert>
        <template v-else>
          <p class="subtext">계정 ID {{ account.accountId }}와 보호자 등록 ID {{ account.lifecycleId }}를 각각 정확히 입력하세요.</p>
          <el-input v-model="accountConfirmation" :disabled="busy" data-test="guardian-account-confirmation" aria-label="삭제 확인 계정 ID" placeholder="계정 ID" />
          <el-input v-model="lifecycleConfirmation" :disabled="busy" data-test="guardian-lifecycle-confirmation" aria-label="삭제 확인 보호자 등록 ID" placeholder="보호자 등록 ID" class="section-gap" />
          <el-checkbox v-model="confirmed" :disabled="busy" data-test="guardian-irreversible-confirmation">{{ operator ? '연결·이용 없는 3년 보유기간 만료와 복구 불가를 확인했습니다.' : '연결된 학생의 열람 권한이 종료되며 복구할 수 없음을 확인했습니다.' }}</el-checkbox>
        </template>
      </template>
    </template>
    <template #footer>
      <el-button :disabled="busy" @click="visible = false">취소</el-button>
      <el-button v-if="preview?.eligible" type="danger" :disabled="!canExecute" :loading="processing" data-test="guardian-execute" @click="execute">{{ operator ? '영구 파기' : '보호자 탈퇴 확정' }}</el-button>
    </template>
  </el-dialog>
</template>

<style scoped>
.subtext { color: var(--el-text-color-secondary); font-size: 13px; line-height: 1.7; }
.section-gap { margin-top: 10px; }
.el-alert, .el-checkbox { margin: 12px 0; }
</style>
