<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { authAPI } from '@/api/client'
import { STUDENT_SIGNUP_CONSENT } from '@/consents/studentSignupV2'
import { useAuthStore } from '@/stores/auth'

const router = useRouter()
const authStore = useAuthStore()
const loading = ref(true)
const submitting = ref(false)
const loggingOut = ref(false)
const loadError = ref('')
const consentVersion = ref('')
const minimumAge = ref(15)
const minimumAgeConfirmed = ref(false)
const privacyConsent = ref(false)
const canSubmit = computed(() => !loading.value && !loadError.value && !submitting.value
  && !loggingOut.value && minimumAgeConfirmed.value && privacyConsent.value)

onMounted(async () => {
  try {
    const { data } = await authAPI.getStudentConsentStatus()
    if (!data.required) {
      await authStore.loadCurrentUser()
      await router.replace('/student/dashboard')
      return
    }
    consentVersion.value = data.consentVersion
    minimumAge.value = data.minimumAge
    if (data.consentVersion !== STUDENT_SIGNUP_CONSENT.version) {
      loadError.value = '동의서가 갱신되었습니다. 관리자에게 문의해 주세요.'
    }
  } catch (error: any) {
    loadError.value = error.response?.data?.message || '동의 정보를 불러오지 못했습니다. 잠시 후 다시 로그인해 주세요.'
  } finally {
    loading.value = false
  }
})

const submit = async () => {
  if (!canSubmit.value) return
  submitting.value = true
  try {
    const { data } = await authAPI.agreeStudentConsent({
      consentVersion: consentVersion.value,
      minimumAgeConfirmed: minimumAgeConfirmed.value,
      privacyConsent: privacyConsent.value,
    })
    if (data.required) throw new Error('동의 처리가 완료되지 않았습니다.')
    await authStore.loadCurrentUser()
    ElMessage.success('개인정보 수집·이용 동의가 완료되었습니다.')
    await router.replace('/student/dashboard')
  } catch (error: any) {
    ElMessage.error(error.response?.data?.message || '동의를 완료하지 못했습니다. 다시 시도해 주세요.')
  } finally {
    submitting.value = false
  }
}

const decline = async () => {
  if (loggingOut.value || submitting.value) return
  loggingOut.value = true
  try {
    await authStore.logout()
    await router.replace('/login')
  } catch {
    ElMessage.error('로그아웃에 실패했습니다. 다시 시도해 주세요.')
  } finally {
    loggingOut.value = false
  }
}
</script>

<template>
  <main class="consent-page">
    <el-card v-loading="loading" class="consent-card" shadow="never">
      <template #header>
        <h1>개인정보 수집·이용 동의</h1>
        <p>학생 본인의 동의와 만 {{ minimumAge }}세 이상 여부를 확인합니다.</p>
      </template>
      <el-alert v-if="loadError" :title="loadError" type="error" :closable="false" show-icon />
      <template v-else-if="!loading">
        <el-alert title="기존 동의 기록은 유지됩니다. 새 동의를 완료한 뒤 서비스를 이용할 수 있습니다."
          type="info" :closable="false" show-icon />
        <section v-for="section in STUDENT_SIGNUP_CONSENT.sections" :key="section.heading" class="consent-section">
          <h2>{{ section.heading }}</h2>
          <dl><template v-for="row in section.rows" :key="row.label"><dt>{{ row.label }}</dt><dd>{{ row.value }}</dd></template></dl>
        </section>
        <div class="agreements">
          <el-checkbox v-model="minimumAgeConfirmed" :disabled="submitting || loggingOut">나는 만 {{ minimumAge }}세 이상입니다. (필수)</el-checkbox>
          <el-checkbox v-model="privacyConsent" :disabled="submitting || loggingOut">위 개인정보 수집·이용 내용을 확인했으며 동의합니다. (필수)</el-checkbox>
        </div>
        <el-button type="primary" :disabled="!canSubmit" :loading="submitting" class="agree-button" @click="submit">동의하고 계속하기</el-button>
      </template>
      <p class="decline-note">동의하지 않으면 로그아웃됩니다. 기존 기록을 삭제하거나 동의를 철회하는 처리는 아닙니다. 철회·삭제를 원하면 학원 관리자에게 요청해 주세요.</p>
      <el-button :disabled="submitting" :loading="loggingOut" class="decline-button" @click="decline">동의하지 않고 로그아웃</el-button>
    </el-card>
  </main>
</template>

<style scoped>
.consent-page { padding: 12px 0; }
.consent-card { max-width: 720px; margin: 0 auto; border-radius: 12px; }
h1 { margin: 0; font-size: 22px; } p { color: #606266; line-height: 1.6; }
.consent-section { margin: 24px 0; } h2 { font-size: 16px; }
dl { display: grid; grid-template-columns: 100px 1fr; font-size: 14px; line-height: 1.6; }
dt, dd { margin: 0; padding: 10px; border-bottom: 1px solid #e4e7ed; } dt { font-weight: 600; }
.agreements { display: flex; flex-direction: column; gap: 12px; margin: 24px 0; }
.agreements :deep(.el-checkbox) { height: auto; align-items: flex-start; }
.agreements :deep(.el-checkbox__label) { white-space: normal; line-height: 1.5; }
.agree-button, .decline-button { width: 100%; margin-left: 0; }
.decline-note { margin: 20px 0 8px; font-size: 13px; }
@media (max-width: 480px) { dl { grid-template-columns: 80px 1fr; } dt, dd { padding: 8px 4px; } }
</style>
