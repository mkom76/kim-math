<script setup lang="ts">
import { computed, onBeforeUnmount, reactive, ref, watch } from 'vue'
import { ElMessageBox } from 'element-plus'
import SmsComposerDialog from './SmsComposerDialog.vue'
import { useAuthStore } from '@/stores/auth'
import { smsAPI, smsError, type SmsAccount, type SmsBalance } from '@/api/sms'

const auth = useAuthStore()
const account = ref<SmsAccount | null>(null)
const balance = ref<SmsBalance | null>(null)
const directVisible = ref(false)
const busy = ref(false)
const error = ref('')
const form = reactive({ apiKey: '', apiSecret: '', sender: '' })
let generation = 0
const canSave = computed(() => account.value?.available && form.apiSecret.trim() && form.apiKey.trim() && form.sender.trim())

async function load() {
  const run = ++generation
  directVisible.value = false
  account.value = null
  balance.value = null
  Object.assign(form, { apiKey: '', apiSecret: '', sender: '' })
  error.value = ''
  busy.value = true
  try {
    const response = await smsAPI.getAccount()
    if (run !== generation) return
    account.value = response.data
    form.sender = response.data.sender ?? ''
    if (response.data.available && response.data.connected) await loadBalance(run)
  } catch (cause) {
    if (run === generation) error.value = smsError(cause, '문자 연결 정보를 불러오지 못했습니다.')
  } finally {
    if (run === generation) busy.value = false
  }
}

async function loadBalance(run = generation) {
  busy.value = true
  error.value = ''
  try {
    const response = await smsAPI.getBalance()
    if (run === generation) balance.value = response.data
  } catch (cause) {
    if (run === generation) {
      balance.value = null
      error.value = smsError(cause, '솔라피 잔액과 단가를 확인하지 못했습니다.')
    }
  } finally {
    if (run === generation) busy.value = false
  }
}

async function save() {
  if (!canSave.value || busy.value) return
  const run = generation
  busy.value = true
  error.value = ''
  const data = { apiKey: form.apiKey.trim(), apiSecret: form.apiSecret.trim(), sender: form.sender.trim() }
  form.apiKey = ''
  form.apiSecret = ''
  try {
    const response = await smsAPI.saveAccount(data)
    if (run !== generation) return
    account.value = response.data
    form.sender = response.data.sender ?? ''
    balance.value = null
    await loadBalance(run)
  } catch (cause) {
    if (run === generation) error.value = smsError(cause, '연결하지 못했습니다. API Key와 Secret을 다시 입력해 주세요.')
  } finally {
    if (run === generation) busy.value = false
  }
}

async function disconnect() {
  const run = generation
  try {
    await ElMessageBox.confirm('내 솔라피 계정의 문자 연결을 해제할까요?', '문자 연결 해제', {
      confirmButtonText: '연결 해제', cancelButtonText: '취소', type: 'warning',
    })
  } catch { return }
  if (run !== generation || busy.value) return
  busy.value = true
  error.value = ''
  try {
    await smsAPI.disconnectAccount()
    if (run === generation) await load()
  } catch (cause) {
    if (run === generation) error.value = smsError(cause, '연결을 해제하지 못했습니다.')
  } finally {
    if (run === generation) busy.value = false
  }
}

watch(() => [auth.userId, auth.activeAcademyId, auth.activeRole], load, { immediate: true })
onBeforeUnmount(() => { generation++ })
</script>

<template>
  <el-card shadow="never" style="margin-bottom: 24px" data-test="sms-account-settings" v-loading="busy">
    <template #header><strong>내 문자 계정 연결</strong></template>
    <p class="sms-description">API Key를 발급한 솔라피 조직에 본인 명의의 발신번호를 등록해 주세요. 연결할 때는 계정과 발신번호만 확인하며 문자는 발송되지 않습니다.</p>
    <p v-if="auth.isAssistant" class="sms-description">조교 본인의 솔라피 계정을 연결하세요. 배정된 반의 대표 보호자에게만 보낼 수 있으며, 요금은 본인 계정에서 차감됩니다.</p>
    <el-alert v-if="error" :title="error" type="error" :closable="false" show-icon />
    <el-alert v-if="account?.message" :title="account.message" type="info" :closable="false" />
    <template v-if="account">
      <div class="sms-actions">
        <a href="https://console.solapi.com/senderids" target="_blank" rel="noopener noreferrer">발신번호 등록·상태 확인 ↗</a>
        <a href="https://console.solapi.com/credentials" target="_blank" rel="noopener noreferrer">API Key 관리 ↗</a>
      </div>
      <details class="sms-permissions" :open="/\(HTTP (401|403)\)/.test(error)">
        <summary>솔라피 API Key 권한과 허용 IP 확인</summary>
        <ul>
          <li>계정 연결에 잔액 조회 <code>cash:read</code>와 발신번호 조회 <code>senderid:read</code>가 필요합니다.</li>
          <li>예상 비용과 발송 전 잔액 확인에 단가 조회 <code>pricing:read</code>가 필요합니다.</li>
          <li>단문 발송은 <code>message:send-sms</code>, 장문 발송은 <code>message:send-lms</code>, 결과 조회는 <code>message:read</code>를 선택하세요.</li>
          <li>문자 발송용 키에는 서버의 공인 IP를 직접 등록하세요. 로컬 테스트 때는 솔라피의 최근 거절된 IP와 이 컴퓨터가 사용하는 공인 IP가 일치하는지 확인하세요.</li>
        </ul>
        <a href="https://solapi.com/developers/api/authority" target="_blank" rel="noopener noreferrer">솔라피 권한 가이드 ↗</a>
      </details>
      <p class="sms-actions">
        <el-tag :type="account.connected ? 'success' : 'info'">{{ account.connected ? '솔라피 연결됨' : '연결 안 됨' }}</el-tag>
        <span v-if="account.connected">발신번호 {{ account.sender }}</span>
      </p>
      <div v-if="balance" class="sms-funds" data-test="sms-balance">
        <strong>잔액 {{ balance.balance.toLocaleString() }}원 · 포인트 {{ balance.point.toLocaleString() }}P</strong>
        <div>단문 {{ balance.smsPrice }}원 · 장문 {{ balance.lmsPrice }}원</div>
        <div class="sms-description">잔액과 포인트 기준으로 SMS {{ balance.smsRemaining.toLocaleString() }}건 / LMS {{ balance.lmsRemaining.toLocaleString() }}건을 보낼 수 있습니다. 하루 발송 한도는 별도입니다.</div>
      </div>
      <div v-if="account.connected && account.available && !auth.isAssistant" class="sms-actions sms-direct">
        <el-button :disabled="busy" data-test="sms-direct" @click="directVisible = true">수신번호 직접 입력</el-button>
        <SmsComposerDialog v-if="directVisible" v-model:visible="directVisible" direct :student-ids="[]" @sent="loadBalance()" />
      </div>
      <el-form :model="form" label-width="110px" class="sms-account-form" @submit.prevent="save">
        <el-form-item label="API Key">
          <el-input v-model="form.apiKey" type="password" autocomplete="new-password" placeholder="솔라피 API Key" :disabled="!account.available || busy" />
        </el-form-item>
        <el-form-item label="API Secret">
          <el-input v-model="form.apiSecret" type="password" autocomplete="new-password" placeholder="솔라피 API Secret" :disabled="!account.available || busy" />
          <span class="sms-description">두 값은 암호화해 저장합니다. 연결 정보를 변경할 때만 다시 입력해 주세요.</span>
        </el-form-item>
        <el-form-item label="발신번호">
          <el-input v-model="form.sender" autocomplete="off" placeholder="솔라피에서 승인된 번호" :disabled="!account.available || busy" />
        </el-form-item>
        <el-form-item>
          <el-button type="primary" :disabled="!canSave || busy" :loading="busy" data-test="sms-account-save" @click="save">{{ account.connected ? '연결 정보 변경' : '연결하기' }}</el-button>
          <el-button v-if="account.connected" :disabled="busy" @click="disconnect">연결 해제</el-button>
        </el-form-item>
      </el-form>
      <div class="sms-actions">
        <el-button v-if="account.connected" :disabled="busy" @click="loadBalance()">잔액 새로고침</el-button>
        <a href="https://console.solapi.com/" target="_blank" rel="noopener noreferrer">솔라피 콘솔 열기 ↗</a>
      </div>
    </template>
    <el-button v-else-if="!busy" @click="load">다시 불러오기</el-button>
  </el-card>
</template>

<style scoped>
.sms-description { color: var(--el-text-color-secondary); font-size: 13px; line-height: 1.6; }
.sms-funds { padding: 12px 16px; margin-bottom: 18px; line-height: 1.8; background: var(--el-fill-color-light); border-radius: 8px; }
.sms-permissions { font-size: 13px; margin: 14px 0; line-height: 1.65; color: var(--el-text-color-regular); }
.sms-permissions summary { cursor: pointer; color: var(--el-color-primary); }
.sms-permissions ul { padding-left: 20px; margin: 6px 0; }
.sms-direct { margin: 0 0 20px; }
.sms-account-form { max-width: 560px; }
.sms-actions { display: flex; gap: 16px; align-items: center; flex-wrap: wrap; }
.el-alert { margin: 12px 0; }
</style>
