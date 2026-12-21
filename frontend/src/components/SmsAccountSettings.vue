<script setup lang="ts">
import { computed, onBeforeUnmount, reactive, ref, watch } from 'vue'
import { ElMessageBox } from 'element-plus'
import { useAuthStore } from '@/stores/auth'
import { smsAPI, smsError, type SmsAccount, type SmsBalance } from '@/api/sms'

const auth = useAuthStore()
const account = ref<SmsAccount | null>(null)
const balance = ref<SmsBalance | null>(null)
const busy = ref(false)
const error = ref('')
const form = reactive({ userId: '', apiKey: '', sender: '' })
let generation = 0
const canSave = computed(() => account.value?.available && form.userId.trim() && form.apiKey.trim() && form.sender.trim())

async function load() {
  const run = ++generation
  account.value = null
  balance.value = null
  Object.assign(form, { userId: '', apiKey: '', sender: '' })
  error.value = ''
  busy.value = true
  try {
    const response = await smsAPI.getAccount()
    if (run !== generation) return
    account.value = response.data
    form.userId = response.data.userId ?? ''
    form.sender = response.data.sender ?? ''
    if (response.data.available && response.data.connected) await loadBalance(run)
  } catch (cause) {
    if (run === generation) error.value = smsError(cause, '문자 연결 정보를 불러오지 못했습니다.')
  } finally {
    if (run === generation) busy.value = false
  }
}

async function loadBalance(run = generation) {
  try {
    const response = await smsAPI.getBalance()
    if (run === generation) balance.value = response.data
  } catch (cause) {
    if (run === generation) error.value = smsError(cause, '잔여 발송 건수를 확인하지 못했습니다.')
  }
}

async function save() {
  if (!canSave.value || busy.value) return
  const run = generation
  busy.value = true
  error.value = ''
  const data = { userId: form.userId.trim(), apiKey: form.apiKey.trim(), sender: form.sender.trim() }
  form.apiKey = ''
  try {
    const response = await smsAPI.saveAccount(data)
    if (run !== generation) return
    account.value = response.data
    await loadBalance(run)
  } catch (cause) {
    if (run === generation) error.value = smsError(cause, '연결하지 못했습니다. API Key를 다시 입력해 주세요.')
  } finally {
    if (run === generation) busy.value = false
  }
}

async function disconnect() {
  const run = generation
  try {
    await ElMessageBox.confirm('내 알리고 계정의 문자 연결을 해제할까요?', '문자 연결 해제', {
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

watch(() => [auth.userId, auth.activeAcademyId], load, { immediate: true })
onBeforeUnmount(() => { generation++ })
</script>

<template>
  <el-card shadow="never" style="margin-bottom: 24px" data-test="sms-account-settings" v-loading="busy">
    <template #header><strong>내 문자 계정 연결</strong></template>
    <p class="sms-description">선생님 본인의 알리고 계정을 연결합니다. 발송 비용은 내 알리고 잔액에서 차감되며, 충전은 알리고에서 직접 합니다.</p>
    <el-alert v-if="error" :title="error" type="error" :closable="false" show-icon />
    <el-alert v-if="account?.message" :title="account.message" type="info" :closable="false" />
    <el-alert v-if="account?.testMode" title="테스트 모드입니다. 실제 문자 발송과 잔액 차감 없이 연동만 확인합니다." type="warning" :closable="false" show-icon />
    <template v-if="account">
      <p><el-tag :type="account.connected ? 'success' : 'info'">{{ account.connected ? '연결됨' : '연결 안 됨' }}</el-tag></p>
      <p v-if="balance" data-test="sms-balance">잔여 발송 가능 건수 · SMS {{ balance.smsRemaining.toLocaleString() }}건 / LMS {{ balance.lmsRemaining.toLocaleString() }}건</p>
      <el-form :model="form" label-width="110px" class="sms-account-form" @submit.prevent="save">
        <el-form-item label="알리고 ID">
          <el-input v-model="form.userId" autocomplete="off" placeholder="본인 알리고 계정 ID" :disabled="!account.available || busy" />
        </el-form-item>
        <el-form-item label="API Key">
          <el-input v-model="form.apiKey" type="password" autocomplete="new-password" placeholder="새로 연결할 때만 입력" :disabled="!account.available || busy" />
          <span class="sms-description">저장된 Key는 화면에 표시하지 않습니다. 변경하려면 다시 입력해 주세요.</span>
        </el-form-item>
        <el-form-item label="발신번호">
          <el-input v-model="form.sender" autocomplete="off" placeholder="알리고에서 승인된 번호" :disabled="!account.available || busy" />
        </el-form-item>
        <el-form-item>
          <el-button type="primary" :disabled="!canSave || busy" :loading="busy" data-test="sms-account-save" @click="save">{{ account.connected ? '연결 정보 변경' : '연결하기' }}</el-button>
          <el-button v-if="account.connected" :disabled="busy" @click="disconnect">연결 해제</el-button>
        </el-form-item>
      </el-form>
      <div class="sms-actions">
        <el-button v-if="account.connected" :disabled="busy" @click="loadBalance()">잔여 건수 새로고침</el-button>
        <a href="https://smartsms.aligo.in/" target="_blank" rel="noopener noreferrer">알리고 가입·충전하기 ↗</a>
      </div>
    </template>
    <el-button v-else-if="!busy" @click="load">다시 불러오기</el-button>
  </el-card>
</template>

<style scoped>
.sms-description { color: var(--el-text-color-secondary); font-size: 13px; line-height: 1.6; }
.sms-account-form { max-width: 560px; }
.sms-actions { display: flex; gap: 16px; align-items: center; flex-wrap: wrap; }
.el-alert { margin: 12px 0; }
</style>
