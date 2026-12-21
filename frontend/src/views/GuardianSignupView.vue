<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { authAPI } from '@/api/client'
import { GUARDIAN_SIGNUP_CONSENT } from '@/consents/guardianSignupV1'
import { useAuthStore } from '@/stores/auth'

const router = useRouter()
const authStore = useAuthStore()
const loading = ref(true)
const submitting = ref(false)
const loadError = ref('')
const consentVersion = ref('')
const phoneLast4 = ref('')
const privacyConsent = ref(false)
const canSubmit = computed(() =>
  !loading.value && !loadError.value && consentVersion.value === GUARDIAN_SIGNUP_CONSENT.version
  && /^\d{4}$/.test(phoneLast4.value) && privacyConsent.value && !submitting.value,
)

onMounted(async () => {
  try {
    const { data } = await authAPI.getGuardianKakaoSignupStatus()
    consentVersion.value = data.consentVersion
    if (data.consentVersion !== GUARDIAN_SIGNUP_CONSENT.version) loadError.value = '동의서가 갱신되었습니다.'
  } catch (error: any) {
    loadError.value = error.response?.data?.message || '보호자 가입 요청이 만료되었습니다.'
  } finally {
    loading.value = false
  }
})

const submit = async () => {
  if (!canSubmit.value) return
  submitting.value = true
  try {
    await authAPI.completeGuardianKakaoSignup({
      parentPhoneLast4: phoneLast4.value,
      consentVersion: consentVersion.value,
      privacyConsent: privacyConsent.value,
    })
    await authStore.loadCurrentUser()
    ElMessage.success('보호자 계정이 연결되었습니다.')
    await router.replace('/guardian')
  } catch (error: any) {
    ElMessage.error(error.response?.data?.message || '보호자 가입을 완료하지 못했습니다.')
  } finally {
    submitting.value = false
  }
}
</script>

<template>
  <main class="signup-page">
    <el-card v-loading="loading" class="signup-card" shadow="never">
      <template #header><h1>{{ GUARDIAN_SIGNUP_CONSENT.title }}</h1></template>
      <el-alert v-if="loadError" :title="loadError" type="error" :closable="false" show-icon>
        <template #default><el-button style="margin-top: 12px" @click="router.replace('/login')">로그인으로 돌아가기</el-button></template>
      </el-alert>
      <template v-else-if="!loading">
        <el-form label-position="top">
          <el-form-item label="등록된 보호자 휴대폰 뒤 4자리">
            <p class="phone-hint">학원에 등록된 대표 또는 추가 보호자 번호 중 본인 번호를 사용해 주세요.</p>
            <el-input v-model="phoneLast4" inputmode="numeric" maxlength="4" placeholder="0000"
              @input="(value: string) => (phoneLast4 = value.replace(/\D/g, '').slice(0, 4))" />
          </el-form-item>
        </el-form>
        <section v-for="section in GUARDIAN_SIGNUP_CONSENT.sections" :key="section.heading">
          <h2>{{ section.heading }}</h2>
          <table><tbody><tr v-for="row in section.rows" :key="row.label"><th>{{ row.label }}</th><td>{{ row.value }}</td></tr></tbody></table>
        </section>
        <el-checkbox v-model="privacyConsent" class="consent-check">위 개인정보 수집·이용 내용을 확인했으며 동의합니다. (필수)</el-checkbox>
        <el-button type="primary" size="large" style="width: 100%" :disabled="!canSubmit" :loading="submitting" @click="submit">동의하고 연결 완료</el-button>
      </template>
    </el-card>
  </main>
</template>

<style scoped>
.phone-hint { margin: 0 0 8px; font-size: 13px; line-height: 1.5; color: var(--el-text-color-regular); }
.signup-page { min-height: 100vh; padding: 32px 16px; background: #f5f7fa; }
.signup-card { max-width: 720px; margin: 0 auto; border-radius: 12px; }
h1 { margin: 0; font-size: 24px; } section { margin: 24px 0; } h2 { font-size: 16px; }
table { width: 100%; border-collapse: collapse; font-size: 13px; } th, td { padding: 10px 12px; border: 1px solid #e4e7ed; text-align: left; vertical-align: top; } th { width: 120px; background: #fafafa; }
.consent-check { margin: 0 0 24px; white-space: normal; }
</style>
