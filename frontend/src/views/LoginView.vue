<script setup lang="ts">
import { ref, onMounted } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { authAPI } from '@/api/client'
import { useAuthStore } from '@/stores/auth'
import { isNativeApp } from '@/utils/platform'
import { clearCredential } from '@/utils/credentialStore'
import { initPushNotifications } from '@/utils/push'
import appIconUrl from '@/assets/app-icon.svg'

const router = useRouter()
const route = useRoute()
const authStore = useAuthStore()
const nativeApp = isNativeApp()
const activeTab = ref('student')
const loading = ref(false)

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

    // Request push permission and register device token (no-op on web).
    initPushNotifications(router).catch(() => {
      /* best effort */
    })

    router.push('/student/dashboard')
    return true
  } catch (error: any) {
    const message = error.response?.data?.message || '로그인에 실패했습니다'
    ElMessage.error(message)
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
      ElMessage.warning('신규 보호자 가입은 학생이 보낸 초대 링크에서 시작해 주세요.')
    } else {
      ElMessage.error('카카오 로그인에 실패했습니다. 잠시 후 다시 시도해 주세요.')
    }
  }
})

const handleKakaoLogin = () => window.location.assign(authAPI.kakaoLoginUrl('teacher'))
const handleStudentKakaoLogin = () => window.location.assign(authAPI.kakaoLoginUrl('student'))
const handleGuardianKakaoLogin = () => window.location.assign(authAPI.kakaoLoginUrl('guardian'))

const handleTeacherLogin = async () => {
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
  } catch (error: any) {
    const message = error.response?.data?.message || '로그인에 실패했습니다'
    ElMessage.error(message)
  } finally {
    loading.value = false
  }
}
</script>

<template>
  <div
    style="
      min-height: 80vh;
      display: flex;
      align-items: center;
      justify-content: center;
      background: linear-gradient(135deg, #f5f7fa, #ffffff);
    "
  >
    <div style="max-width: 500px; width: 100%; padding: 16px">
      <el-card shadow="always" style="border-radius: 16px">
        <template #header>
          <div style="text-align: center; padding: 16px 0">
            <img
              :src="appIconUrl"
              alt="킴매스"
              style="
                display: block;
                width: 80px;
                height: 80px;
                margin: 0 auto 16px;
                border-radius: 20px;
              "
            />
            <h2 style="font-size: 28px; font-weight: 700; margin: 0; color: #303133">로그인</h2>
            <p style="color: #909399; margin-top: 8px; font-size: 14px">학원 관리 시스템</p>
          </div>
        </template>

        <el-tabs v-model="activeTab" style="margin-top: 16px">
          <!-- Student Login Tab -->
          <el-tab-pane label="학생 로그인" name="student">
            <template v-if="!nativeApp">
              <el-button class="kakao-login-button" style="width: 100%; margin-top: 24px" @click="handleStudentKakaoLogin">
                카카오로 가입·로그인
              </el-button>
              <el-divider>또는 기존 학생 계정</el-divider>
            </template>
            <el-form
              :model="studentForm"
              label-position="left"
              label-width="60px"
              style="margin-top: 24px"
            >
              <el-form-item label="학생 ID">
                <el-input
                  v-model="studentForm.studentId"
                  :controls="false"
                  placeholder="학생 ID를 입력하세요"
                  style="width: 100%"
                  :min="1"
                />
              </el-form-item>
              <el-form-item label="PIN">
                <el-input
                  v-model="studentForm.pin"
                  type="password"
                  placeholder="4자리 PIN을 입력하세요"
                  maxlength="4"
                  show-password
                  @keyup.enter="handleStudentLogin"
                />
              </el-form-item>
              <el-form-item>
                <el-checkbox v-model="studentForm.rememberMe"> 로그인 유지 </el-checkbox>
              </el-form-item>
              <el-form-item>
                <el-button
                  type="primary"
                  style="width: 100%"
                  :loading="loading"
                  @click="handleStudentLogin"
                >
                  로그인
                </el-button>
              </el-form-item>
            </el-form>
          </el-tab-pane>

          <!-- Teacher Login Tab -->
          <el-tab-pane v-if="!nativeApp" label="선생님 로그인" name="teacher">
            <el-button class="kakao-login-button" style="width: 100%; margin-top: 24px" @click="handleKakaoLogin">
              카카오로 로그인
            </el-button>
            <el-divider>또는 기존 선생님 계정</el-divider>
            <el-form
              :model="teacherForm"
              label-position="left"
              label-width="60px"
              style="margin-top: 24px"
            >
              <el-form-item label="아이디">
                <el-input v-model="teacherForm.username" placeholder="아이디를 입력하세요" />
              </el-form-item>
              <el-form-item label="PIN">
                <el-input
                  v-model="teacherForm.pin"
                  type="password"
                  placeholder="6자리 PIN을 입력하세요"
                  maxlength="6"
                  show-password
                  @keyup.enter="handleTeacherLogin"
                />
              </el-form-item>
              <el-form-item>
                <el-checkbox v-model="teacherForm.rememberMe"> 로그인 유지 </el-checkbox>
              </el-form-item>
              <el-form-item>
                <el-button
                  type="success"
                  style="width: 100%"
                  :loading="loading"
                  @click="handleTeacherLogin"
                >
                  로그인
                </el-button>
              </el-form-item>
            </el-form>
          </el-tab-pane>

          <el-tab-pane v-if="!nativeApp" label="보호자 로그인" name="guardian">
            <div style="margin-top: 24px">
              <el-button class="kakao-login-button" style="width: 100%" @click="handleGuardianKakaoLogin">
                카카오로 로그인
              </el-button>
              <el-alert title="처음 가입하는 보호자는 학생이 보낸 초대 링크가 필요합니다." type="info" :closable="false" style="margin-top: 16px" />
            </div>
          </el-tab-pane>
        </el-tabs>
      </el-card>
      <p style="margin: 14px 0 0; text-align: center; font-size: 13px; color: #909399">
        <el-link type="primary" @click="router.push('/privacy')">개인정보처리방침</el-link>
      </p>
    </div>
  </div>
</template>

<style scoped>
.kakao-login-button {
  border-color: #fee500;
  background: #fee500;
  color: #191919;
  font-weight: 700;
}
</style>
