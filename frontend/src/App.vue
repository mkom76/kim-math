<script setup lang="ts">
import { RouterView } from 'vue-router'
import { ref, computed, onBeforeUnmount, onMounted, watch } from 'vue'
import { useRouter, useRoute } from 'vue-router'
import { ElMessage } from 'element-plus'
import { authAPI } from '@/api/client'
import type { AuthResponse } from '@/api/client'
import AcademySwitcher from '@/components/AcademySwitcher.vue'
import StudentBottomNav from '@/components/StudentBottomNav.vue'
import StudentBottomNavV2 from '@/components/StudentBottomNavV2.vue'
import StudentClassSwitcher from '@/components/StudentClassSwitcher.vue'
import appIconUrl from '@/assets/app-icon.svg'
import { useAuthStore } from '@/stores/auth'
import { useStudentUiMode } from '@/composables/useStudentUiMode'
import { initPushNotifications } from '@/utils/push'

const router = useRouter()
const route = useRoute()

const authStore = useAuthStore()
const { mode: studentUiMode } = useStudentUiMode()

const currentUser = ref<AuthResponse>({})
const drawerVisible = ref(false)

const isLoginPage = computed(() => route.path === '/login')
const isExamTimer = computed(() => route.path === '/exam-timer')
const isTeacherRoute = computed(
  () => currentUser.value.role === 'TEACHER' && !isLoginPage.value && !isExamTimer.value,
)
const isStudentRoute = computed(() => currentUser.value.role === 'STUDENT')
const isStudentConsentGate = computed(
  () => route.name === 'student-consent' || authStore.studentConsentRequired,
)
const isStudentV2 = computed(
  () =>
    studentUiMode.value === 'v2' &&
    isStudentRoute.value && !isStudentConsentGate.value &&
    (route.path.startsWith('/student/') || route.path === '/settings'),
)
// Test-taking screen wants the full viewport; suppress bottom nav there.
const isTestTaking = computed(() => /^\/student\/tests\/[^/]+$/.test(route.path))
const showStudentNav = computed(
  () => isStudentRoute.value && !isStudentConsentGate.value && route.path.startsWith('/student/') && !isTestTaking.value,
)
const showStudentClassSwitcher = computed(
  () =>
    isStudentRoute.value && !isStudentConsentGate.value &&
    route.path.startsWith('/student/') &&
    !isTestTaking.value &&
    !isStudentV2.value,
)

const fetchCurrentUser = async () => {
  try {
    const response = await authAPI.getCurrentUser()
    currentUser.value = response.data
    // Also hydrate the auth store so AcademySwitcher and other components have state
    if (response.data.userId) {
      await authStore.loadCurrentUser()
    }
  } catch {
    // Do not leave stale role state behind after logout or session expiry.
    currentUser.value = {}
  }
}

const handleSelect = (index: string) => {
  router.push(index)
  drawerVisible.value = false // Close drawer after navigation
}

const handleLogout = async () => {
  try {
    await authStore.logout()
    currentUser.value = {}
    ElMessage.success('로그아웃 되었습니다')
    router.push('/login')
  } catch (error) {
    console.error('Logout failed:', error)
    ElMessage.error('로그아웃에 실패했습니다')
  }
}

const handleStudentConsentRequired = () => {
  authStore.studentConsentRequired = true
  if (route.name !== 'student-consent') void router.replace('/student/consent')
}

onMounted(() => {
  window.addEventListener('student-consent-required', handleStudentConsentRequired)
  void fetchCurrentUser()
})

watch(
  () => authStore.role === 'STUDENT' && !isStudentConsentGate.value,
  (canRegister) => {
    if (!canRegister) return
    initPushNotifications(router).catch(() => {
      /* best effort */
    })
  },
  { immediate: true },
)

// Refetch user when route changes (e.g., after login)
watch(
  () => route.path,
  () => {
    fetchCurrentUser()
  },
)

// The legacy shell intentionally keeps its desktop padding. Remove it only while
// the opt-in student UI is active so compact phones can use the full viewport.
watch(
  isStudentV2,
  (enabled) => {
    document.getElementById('app')?.classList.toggle('student-ui-v2-root', enabled)
  },
  { immediate: true },
)

onBeforeUnmount(() => {
  window.removeEventListener('student-consent-required', handleStudentConsentRequired)
  document.getElementById('app')?.classList.remove('student-ui-v2-root')
})
</script>

<template>
  <el-container
    class="app-shell"
    :class="{ 'student-ui-v2': isStudentV2, 'teacher-app-shell': isTeacherRoute }"
    style="
      min-height: 100vh;
      min-height: 100dvh;
      background-color: #f5f7fa;
      padding-top: env(safe-area-inset-top);
      padding-bottom: env(safe-area-inset-bottom);
    "
  >
    <!-- Header (Teacher only) -->
    <el-header
      v-if="isTeacherRoute"
      style="background-color: #fff; border-bottom: 1px solid #dcdfe6; padding: 0 20px"
    >
      <div style="display: flex; align-items: center; justify-content: space-between; height: 100%">
        <!-- Left: Hamburger Menu + Logo -->
        <div style="display: flex; align-items: center; gap: 16px">
          <el-button
            type="primary"
            circle
            @click="drawerVisible = true"
            style="width: 40px; height: 40px"
          >
            <svg
              xmlns="http://www.w3.org/2000/svg"
              width="20"
              height="20"
              viewBox="0 0 24 24"
              fill="none"
              stroke="currentColor"
              stroke-width="2"
              stroke-linecap="round"
              stroke-linejoin="round"
            >
              <line x1="3" y1="6" x2="21" y2="6"></line>
              <line x1="3" y1="12" x2="21" y2="12"></line>
              <line x1="3" y1="18" x2="21" y2="18"></line>
            </svg>
          </el-button>

          <div
            style="display: flex; align-items: center; gap: 12px; cursor: pointer"
            @click="router.push('/')"
          >
            <img :src="appIconUrl" alt="" style="width: 36px; height: 36px; border-radius: 9px" />
            <div style="line-height: 1.2">
              <div
                style="
                  font-size: 18px;
                  font-weight: 700;
                  background: linear-gradient(135deg, #409eff, #67c23a);
                  -webkit-background-clip: text;
                  -webkit-text-fill-color: transparent;
                  letter-spacing: 0.5px;
                "
              >
                KIM
              </div>
              <div style="font-size: 13px; font-weight: 600; color: #606266; letter-spacing: 1px">
                MATH
              </div>
            </div>
          </div>
        </div>

        <!-- Right: Academy Switcher + User Info + Logout -->
        <div style="display: flex; align-items: center; gap: 12px">
          <el-button type="primary" plain @click="router.push('/exam-timer')">
            <el-icon style="margin-right: 6px"><Timer /></el-icon>
            시험 타이머
          </el-button>
          <AcademySwitcher />
          <span style="color: #606266; font-size: 14px">{{ currentUser.name }}님</span>
          <el-button type="danger" size="small" @click="handleLogout"> 로그아웃 </el-button>
        </div>
      </div>
    </el-header>

    <!-- Navigation Drawer -->
    <el-drawer v-model="drawerVisible" title="메뉴" direction="ltr" size="280px">
      <el-menu :default-active="route.path" @select="handleSelect">
        <el-menu-item index="/students">
          <el-icon><User /></el-icon>
          <span>학생 관리</span>
        </el-menu-item>

        <el-menu-item index="/tests">
          <el-icon><Document /></el-icon>
          <span>시험 관리</span>
        </el-menu-item>

        <el-menu-item index="/homeworks">
          <el-icon><Notebook /></el-icon>
          <span>숙제 관리</span>
        </el-menu-item>

        <el-menu-item index="/textbooks">
          <el-icon><Collection /></el-icon>
          <span>교재 관리</span>
        </el-menu-item>

        <el-menu-item index="/lessons">
          <el-icon><Calendar /></el-icon>
          <span>수업 관리</span>
        </el-menu-item>

        <el-menu-item index="/clinics">
          <el-icon><MagicStick /></el-icon>
          <span>클리닉 관리</span>
        </el-menu-item>

        <el-divider style="margin: 12px 0" />

        <el-menu-item index="/academies">
          <el-icon><OfficeBuilding /></el-icon>
          <span>학원 관리</span>
        </el-menu-item>

        <el-menu-item index="/academy-classes">
          <el-icon><Grid /></el-icon>
          <span>반 관리</span>
        </el-menu-item>

        <el-divider v-if="authStore.isAdmin" style="margin: 12px 0" />

        <template v-if="authStore.isAdmin">
          <el-menu-item index="/admin/teachers">
            <el-icon><UserFilled /></el-icon>
            <span>선생님 관리</span>
          </el-menu-item>
          <el-menu-item index="/admin/class-owners">
            <el-icon><Avatar /></el-icon>
            <span>반 담당자 / 조교 관리</span>
          </el-menu-item>
        </template>

        <el-divider style="margin: 12px 0" />

        <el-menu-item index="/settings">
          <el-icon><Setting /></el-icon>
          <span>설정</span>
        </el-menu-item>
      </el-menu>
    </el-drawer>

    <!-- Main Content -->
    <el-main
      :class="{
        'student-app-main': isStudentV2,
        'has-student-nav': isStudentV2 && showStudentNav,
      }"
      :style="{
        padding: isLoginPage || isExamTimer || isStudentV2 ? '0' : '24px',
        paddingBottom:
          showStudentNav && !isStudentV2
            ? 'calc(56px + env(safe-area-inset-bottom) + 16px)'
            : undefined,
        backgroundColor: isLoginPage ? '#fff' : isStudentV2 ? undefined : '#f5f7fa',
      }"
    >
      <StudentClassSwitcher v-if="showStudentClassSwitcher" />
      <RouterView />
    </el-main>

    <!-- Student-side bottom navigation (mobile-friendly; native + web). -->
    <StudentBottomNavV2 v-if="showStudentNav && isStudentV2" />
    <StudentBottomNav v-else-if="showStudentNav" />
  </el-container>
</template>

<style scoped>
.el-menu-item.is-active {
  background-color: #ecf5ff !important;
  color: #409eff !important;
}

.el-header {
  box-shadow: 0 1px 4px rgba(0, 21, 41, 0.08);
}

/* Drawer menu styling */
:deep(.el-menu) {
  border-right: none;
}

:deep(.el-drawer__header) {
  margin-bottom: 20px;
  padding-bottom: 16px;
  border-bottom: 1px solid #dcdfe6;
}

:deep(.el-drawer__body) {
  padding: 0;
}
</style>
