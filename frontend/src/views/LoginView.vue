<script setup lang="ts">
import { computed, ref, onMounted } from 'vue'
import { isAxiosError } from 'axios'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { authAPI } from '@/api/client'
import { useAuthStore } from '@/stores/auth'
import { isNativeApp } from '@/utils/platform'
import { clearCredential } from '@/utils/credentialStore'
import appIconUrl from '@/assets/app-icon.png'
import kakaoLoginButtonUrl from '@/assets/kakao-login.svg'

const router = useRouter()
const route = useRoute()
const authStore = useAuthStore()
const nativeApp = isNativeApp()
const loginRoles = [
  { value: 'student', label: '학생' },
  { value: 'guardian', label: '학부모' },
  { value: 'teacher', label: '선생님' },
] as const
const activeTab = ref<'student' | 'guardian' | 'teacher'>('student')
const loading = ref(false)
const kakaoLoginUrl = computed(() => authAPI.kakaoLoginUrl(activeTab.value))
const kakaoHint = computed(() => ({
  student: '처음 연결할 때는 학생 ID와 PIN이 필요해요.',
  guardian: '처음이신가요? 선생님이 보낸 초대 링크에서 시작해 주세요.',
  teacher: '처음에는 아이디·PIN으로 로그인한 후 설정에서 카카오를 연결해 주세요.',
}[activeTab.value]))

// Student login form
const studentForm = ref({
  studentId: undefined as number | undefined,
  pin: '',
  rememberMe: nativeApp,
})

// Teacher login form
const teacherForm = ref({
  username: '',
  pin: '',
  rememberMe: false,
})

const handleStudentLogin = async () => {
  if (loading.value) return
  if (!studentForm.value.studentId) {
    ElMessage.error('학생 ID를 입력해주세요')
    return
  }
  if (!studentForm.value.pin) {
    ElMessage.error('PIN을 입력해주세요')
    return
  }
  await doStudentLogin(
    studentForm.value.studentId,
    studentForm.value.pin,
    studentForm.value.rememberMe,
  )
}

async function doStudentLogin(
  studentId: number,
  pin: string,
  rememberMe: boolean,
): Promise<boolean> {
  loading.value = true
  try {
    const response = await authAPI.studentLogin(studentId, pin, rememberMe)
    const { data } = response

    if (!data.userId) return false

    await authStore.loadCurrentUser()
    ElMessage.success(data.message || '로그인 성공')

    router.push(authStore.studentConsentRequired ? '/student/consent' : '/student/dashboard')
    return true
  } catch (error: unknown) {
    const message: unknown = isAxiosError(error) ? error.response?.data?.message : undefined
    ElMessage.error(typeof message === 'string' && message ? message : '로그인에 실패했습니다')
    return false
  } finally {
    loading.value = false
  }
}

async function clearLegacyQuickLogin(): Promise<void> {
  if (!nativeApp) return
  await clearCredential()
}

onMounted(() => {
  clearLegacyQuickLogin()
  if (nativeApp) return
  const kakao = String(route.query.kakao || '')
  const reason = String(route.query.reason || '')
  if (kakao === 'cancelled') {
    ElMessage.info('카카오 로그인이 취소되었습니다.')
  } else if (kakao === 'unlinked' || reason === 'KAKAO_NOT_LINKED') {
    activeTab.value = 'teacher'
    ElMessage.warning('먼저 기존 선생님 계정으로 로그인한 뒤 설정에서 카카오 계정을 연결해 주세요.')
  } else if (kakao === 'error') {
    if (reason === 'GUARDIAN_INVITE_REQUIRED') {
      activeTab.value = 'guardian'
      ElMessage.warning('신규 보호자 가입은 선생님이 보낸 초대 링크에서 시작해 주세요.')
    } else {
      ElMessage.error('카카오 로그인에 실패했습니다. 잠시 후 다시 시도해 주세요.')
    }
  }
})

const handleTeacherLogin = async () => {
  if (loading.value) return
  if (!teacherForm.value.username) {
    ElMessage.error('아이디를 입력해주세요')
    return
  }
  if (!teacherForm.value.pin) {
    ElMessage.error('PIN을 입력해주세요')
    return
  }

  loading.value = true
  try {
    const response = await authAPI.teacherLogin(
      teacherForm.value.username,
      teacherForm.value.pin,
      teacherForm.value.rememberMe,
    )
    const { data } = response

    if (data.userId) {
      // Hydrate store from server (gives us memberships + active context)
      await authStore.loadCurrentUser()
      await authStore.ensureActiveAcademy()
      ElMessage.success(data.message || '로그인 성공')
      // Redirect to teacher home
      router.push('/')
    }
  } catch (error: unknown) {
    const message: unknown = isAxiosError(error) ? error.response?.data?.message : undefined
    ElMessage.error(typeof message === 'string' && message ? message : '로그인에 실패했습니다')
  } finally {
    loading.value = false
  }
}
</script>

<template>
  <div class="login-page">
    <section class="login-card" aria-label="로그인">
      <header class="login-header">
        <div class="login-brand">
          <img :src="appIconUrl" alt="" width="32" height="32" />
          <h1>김수학</h1>
        </div>
        <p>오늘 수업의 피드백을 확인하세요</p>
      </header>

      <div v-if="!nativeApp" class="login-roles" role="group" aria-label="로그인할 사용자 유형">
        <button
          v-for="role in loginRoles"
          :key="role.value"
          type="button"
          class="login-role"
          :aria-pressed="activeTab === role.value"
          :disabled="loading"
          @click="activeTab = role.value"
        >
          {{ role.label }}
        </button>
      </div>

      <el-form
        v-if="activeTab === 'student'"
        class="login-form"
        :model="studentForm"
        :disabled="loading"
        label-position="top"
        @submit.prevent="handleStudentLogin"
      >
        <el-form-item label="학생 ID" for="student-id">
          <el-input
            id="student-id"
            v-model.number="studentForm.studentId"
            inputmode="numeric"
            autocomplete="username"
            placeholder="학원에서 받은 학생 ID"
          />
        </el-form-item>
        <el-form-item label="PIN" for="student-pin">
          <el-input
            id="student-pin"
            v-model="studentForm.pin"
            type="password"
            inputmode="numeric"
            autocomplete="current-password"
            placeholder="4자리 PIN"
            maxlength="4"
            show-password
          />
        </el-form-item>
        <el-checkbox v-model="studentForm.rememberMe" class="login-remember">
          로그인 유지
        </el-checkbox>
        <el-button class="login-submit" type="primary" native-type="submit" :loading="loading">
          로그인
        </el-button>
      </el-form>

      <el-form
        v-else-if="!nativeApp && activeTab === 'teacher'"
        class="login-form"
        :model="teacherForm"
        :disabled="loading"
        label-position="top"
        @submit.prevent="handleTeacherLogin"
      >
        <el-form-item label="아이디" for="teacher-id">
          <el-input
            id="teacher-id"
            v-model="teacherForm.username"
            autocomplete="username"
            placeholder="선생님 아이디"
          />
        </el-form-item>
        <el-form-item label="PIN" for="teacher-pin">
          <el-input
            id="teacher-pin"
            v-model="teacherForm.pin"
            type="password"
            inputmode="numeric"
            autocomplete="current-password"
            placeholder="6자리 PIN"
            maxlength="6"
            show-password
          />
        </el-form-item>
        <el-checkbox v-model="teacherForm.rememberMe" class="login-remember">
          로그인 유지
        </el-checkbox>
        <el-button class="login-submit" type="primary" native-type="submit" :loading="loading">
          로그인
        </el-button>
      </el-form>

      <template v-if="!nativeApp">
        <div v-if="activeTab !== 'guardian'" class="login-divider" aria-hidden="true">또는</div>
        <div class="login-social">
          <a
            class="kakao-login-button"
            :href="kakaoLoginUrl"
            aria-label="카카오 로그인"
            aria-describedby="kakao-login-hint"
            :aria-disabled="loading || undefined"
            :tabindex="loading ? -1 : undefined"
            @click="loading && $event.preventDefault()"
          >
            <img :src="kakaoLoginButtonUrl" alt="" width="224" height="46" aria-hidden="true" />
          </a>
          <p id="kakao-login-hint" class="login-hint">{{ kakaoHint }}</p>
        </div>
      </template>

      <footer class="login-footer">
        <button type="button" class="login-policy" @click="router.push('/privacy')">
          개인정보처리방침
        </button>
      </footer>
    </section>
  </div>
</template>

<style scoped>
:global(#app:has(.login-page)) {
  padding: 0;
}

.login-page {
  --login-ink: #202b40;
  --login-muted: #68758a;
  --login-line: #e5e9f1;
  --el-color-primary: #315adb;
  display: grid;
  place-items: center;
  min-height: 100vh;
  min-height: 100dvh;
  padding: 32px 16px;
  color: var(--login-ink);
  background: #f5f7fa;
}

.login-card {
  width: 100%;
  max-width: 372px;
  padding: 26px;
  border: 1px solid var(--login-line);
  border-radius: 20px;
  background: #fff;
  box-shadow: 0 8px 30px #24345c0d;
}

.login-brand {
  display: flex;
  align-items: center;
  gap: 10px;
  margin-bottom: 9px;
}

.login-brand img {
  border-radius: 9px;
}

.login-brand h1 {
  font-size: 21px;
  font-weight: 700;
  letter-spacing: -0.6px;
  line-height: 1.55;
}

.login-header > p {
  color: var(--login-muted);
  font-size: 13px;
}

.login-roles {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 4px;
  margin: 23px 0;
  padding: 4px;
  border-radius: 12px;
  background: #f1f4f9;
}

.login-role,
.login-policy {
  border: 0;
  background: transparent;
  color: var(--login-muted);
  font: inherit;
  cursor: pointer;
}

.login-role {
  min-height: 40px;
  padding: 7px 4px;
  border-radius: 9px;
  font-size: 14px;
  font-weight: 500;
}

.login-role[aria-pressed='true'] {
  color: var(--login-ink);
  background: #fff;
  box-shadow: 0 1px 4px #202b4014;
}

.login-form {
  display: grid;
  gap: 14px;
}

.login-form :deep(.el-form-item) {
  margin: 0;
}

.login-form :deep(.el-form-item__label) {
  height: auto;
  margin-bottom: 6px;
  padding: 0;
  color: var(--login-ink);
  font-size: 13px;
  font-weight: 600;
  line-height: 20px;
}

.login-form :deep(.el-input__wrapper) {
  min-height: 44px;
  padding: 0 13px;
  border-radius: 10px;
  box-shadow: 0 0 0 1px var(--login-line) inset;
}

.login-form :deep(.el-input__wrapper.is-focus) {
  box-shadow: 0 0 0 2px var(--el-color-primary) inset;
}

.login-form :deep(.el-input__inner) {
  color: var(--login-ink);
  font-size: 14px;
}

.login-form :deep(.el-input__inner::placeholder) {
  color: var(--login-muted);
}

.login-remember {
  height: auto;
  min-height: 24px;
}

.login-remember :deep(.el-checkbox__label) {
  color: var(--login-muted);
  font-size: 12px;
}

.login-submit {
  width: 100%;
  height: 46px;
  margin: 0;
  border-radius: 10px;
  font-size: 14px;
  font-weight: 600;
}

.login-submit :deep(span) {
  font-weight: 600;
}

.login-header + .login-form {
  margin-top: 23px;
}

.login-divider {
  display: flex;
  align-items: center;
  gap: 12px;
  margin: 17px 0;
  color: var(--login-muted);
  font-size: 12px;
}

.login-divider::before,
.login-divider::after {
  content: '';
  flex: 1;
  height: 1px;
  background: var(--login-line);
}

.login-social {
  display: grid;
  gap: 10px;
}

.kakao-login-button,
.kakao-login-button:hover {
  display: flex;
  align-items: center;
  justify-content: center;
  width: 100%;
  height: 48px;
  padding: 0;
  border-radius: 12px;
  background: #fee500;
}

.kakao-login-button img {
  display: block;
  max-width: 100%;
  object-fit: contain;
}

.login-hint {
  color: var(--login-muted);
  font-size: 12px;
  line-height: 1.6;
  text-align: center;
  word-break: keep-all;
  overflow-wrap: anywhere;
}

.login-footer {
  display: flex;
  justify-content: center;
  margin-top: 24px;
}

.login-policy {
  min-height: 32px;
  padding: 5px 0;
  font-size: 12px;
}

.login-role:focus-visible,
.login-policy:focus-visible,
.kakao-login-button:focus-visible {
  outline: 2px solid var(--el-color-primary);
  outline-offset: 3px;
}

.login-role:disabled,
.kakao-login-button[aria-disabled='true'] {
  cursor: wait;
  opacity: 0.6;
}

@media (pointer: coarse) {
  .login-role,
  .login-policy {
    min-height: 44px;
  }

  .login-remember {
    min-height: 38px;
  }

  .login-form :deep(.el-input__inner) {
    font-size: 16px;
  }
}

@media (max-width: 370px) {
  .login-card {
    padding: 22px;
  }
}
</style>
