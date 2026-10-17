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
const loadError = ref('')
const consentVersion = ref('')
const minimumAge = ref(15)
const studentId = ref<number>()
const pin = ref('')
const minimumAgeConfirmed = ref(false)
const privacyConsent = ref(false)

const canSubmit = computed(() =>
  !!studentId.value && /^\d{4}$/.test(pin.value)
  && minimumAgeConfirmed.value && privacyConsent.value && !submitting.value
)

onMounted(async () => {
  try {
    const { data } = await authAPI.getStudentKakaoSignupStatus()
    consentVersion.value = data.consentVersion
    minimumAge.value = data.minimumAge
    if (data.consentVersion !== STUDENT_SIGNUP_CONSENT.version) {
      loadError.value = '동의서가 갱신되었습니다. 관리자에게 문의해 주세요.'
    }
  } catch (error: any) {
    loadError.value = error.response?.data?.message || '카카오 가입 요청이 만료되었습니다. 로그인부터 다시 시작해 주세요.'
  } finally {
    loading.value = false
  }
})

const submit = async () => {
  if (!canSubmit.value || !studentId.value) return
  submitting.value = true
  try {
    await authAPI.completeStudentKakaoSignup({
      studentId: studentId.value,
      pin: pin.value,
      consentVersion: consentVersion.value,
      minimumAgeConfirmed: minimumAgeConfirmed.value,
      privacyConsent: privacyConsent.value,
    })
    await authStore.loadCurrentUser()
    ElMessage.success('카카오 계정 가입이 완료되었습니다.')
    await router.replace('/student/dashboard')
  } catch (error: any) {
    ElMessage.error(error.response?.data?.message || '가입을 완료하지 못했습니다.')
  } finally {
    submitting.value = false
  }
}
</script>

<template>
  <main class="signup-page">
    <el-card v-loading="loading" class="signup-card" shadow="never">
      <template #header>
        <div><h1>{{ STUDENT_SIGNUP_CONSENT.title }}</h1><p>{{ STUDENT_SIGNUP_CONSENT.intro }}</p></div>
      </template>
      <el-alert v-if="loadError" :title="loadError" type="error" :closable="false" show-icon>
        <template #default><el-button style="margin-top: 12px" @click="router.replace('/login')">로그인으로 돌아가기</el-button></template>
      </el-alert>
      <template v-else-if="!loading">
        <el-alert title="학원에서 받은 학생 ID와 기존 4자리 PIN으로 본인 확인을 합니다." type="info" :closable="false" show-icon style="margin-bottom: 20px" />
        <el-form label-position="top">
          <div class="credential-row">
            <el-form-item label="학생 ID"><el-input-number v-model="studentId" :min="1" :controls="false" placeholder="학생 ID" /></el-form-item>
            <el-form-item label="기존 PIN"><el-input v-model="pin" type="password" maxlength="4" show-password placeholder="4자리 PIN" /></el-form-item>
          </div>
        </el-form>
        <section v-for="section in STUDENT_SIGNUP_CONSENT.sections" :key="section.heading" class="consent-section">
          <h2>{{ section.heading }}</h2>
          <table><tbody><tr v-for="row in section.rows" :key="row.label"><th>{{ row.label }}</th><td>{{ row.value }}</td></tr></tbody></table>
        </section>
        <div class="agreements">
          <el-checkbox v-model="minimumAgeConfirmed">나는 만 {{ minimumAge }}세 이상입니다. (필수)</el-checkbox>
          <el-checkbox v-model="privacyConsent">위 개인정보 수집·이용 내용을 확인했으며 동의합니다. (필수)</el-checkbox>
        </div>
        <el-button type="primary" size="large" style="width: 100%" :disabled="!canSubmit" :loading="submitting" @click="submit">동의하고 가입 완료</el-button>
      </template>
    </el-card>
  </main>
</template>

<style scoped>
.signup-page { min-height: 100vh; padding: 32px 16px; background: #f5f7fa; }
.signup-card { max-width: 720px; margin: 0 auto; border-radius: 12px; }
h1 { margin: 0; font-size: 24px; } p { margin: 8px 0 0; color: #606266; }
.credential-row { display: grid; grid-template-columns: 1fr 1fr; gap: 16px; }
.credential-row :deep(.el-input-number), .credential-row :deep(.el-input) { width: 100%; }
.consent-section { margin: 24px 0; } .consent-section h2 { font-size: 16px; margin: 0 0 10px; }
table { width: 100%; border-collapse: collapse; font-size: 13px; } th, td { padding: 10px 12px; border: 1px solid #e4e7ed; text-align: left; vertical-align: top; } th { width: 120px; background: #fafafa; }
.agreements { display: flex; flex-direction: column; gap: 10px; padding: 18px; margin: 24px 0; background: #fafafa; border-radius: 8px; }
@media (max-width: 560px) { .credential-row { grid-template-columns: 1fr; gap: 0; } }
</style>
