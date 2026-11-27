import { createRouter, createWebHistory } from 'vue-router'
import { useAuthStore } from '@/stores/auth'
import { isNativeApp } from '@/utils/platform'

const router = createRouter({
  history: createWebHistory(import.meta.env.BASE_URL),
  routes: [
    {
      path: '/login',
      name: 'login',
      component: () => import('../views/LoginView.vue'),
      meta: { requiresAuth: false }
    },
    {
      path: '/signup/student',
      name: 'student-signup',
      component: () => import('../views/StudentSignupView.vue'),
      meta: { requiresAuth: false }
    },
    {
      path: '/guardian/join',
      name: 'guardian-join',
      component: () => import('../views/GuardianJoinView.vue'),
      meta: { requiresAuth: false }
    },
    {
      path: '/signup/guardian',
      name: 'guardian-signup',
      component: () => import('../views/GuardianSignupView.vue'),
      meta: { requiresAuth: false }
    },
    {
      path: '/guardian',
      name: 'guardian-dashboard',
      component: () => import('../views/GuardianDashboardView.vue'),
      meta: { requiresAuth: true, requiresRole: 'GUARDIAN' }
    },
    {
      path: '/consent/:token',
      name: 'consent',
      component: () => import('../views/ConsentView.vue'),
      meta: { requiresAuth: false }
    },
    {
      path: '/privacy',
      name: 'privacy',
      component: () => import('../views/PrivacyPolicyView.vue'),
      meta: { requiresAuth: false }
    },
    {
      path: '/no-academy',
      name: 'no-academy',
      component: () => import('../views/NoAcademyView.vue'),
      meta: { requiresAuth: true }
    },
    {
      path: '/',
      redirect: '/students'
    },
    {
      path: '/students',
      name: 'students',
      component: () => import('../views/StudentsView.vue'),
      meta: { requiresAuth: true, requiresRole: 'TEACHER' }
    },
    {
      path: '/students/:id',
      name: 'student-detail',
      component: () => import('../views/StudentDetailView.vue'),
      meta: { requiresAuth: true, requiresRole: 'TEACHER' }
    },
    {
      path: '/students/:id/feedback',
      name: 'student-feedback',
      component: () => import('../views/StudentDailyFeedbackView.vue'),
      meta: { requiresAuth: true, requiresRole: 'TEACHER' }
    },
    {
      path: '/tests',
      name: 'tests',
      component: () => import('../views/TestsView.vue'),
      meta: { requiresAuth: true, requiresRole: 'TEACHER' }
    },
    {
      path: '/solution-notebook',
      name: 'solution-notebook',
      component: () => import('../views/HandwrittenSolutionView.vue'),
      meta: { requiresAuth: true, requiresRole: 'TEACHER' }
    },
    {
      path: '/student/solution-notebook',
      name: 'student-solution-notebook',
      component: () => import('../views/HandwrittenSolutionView.vue'),
      meta: { requiresAuth: true, requiresRole: 'STUDENT' }
    },
    {
      path: '/exam-timer',
      name: 'exam-timer',
      component: () => import('../views/ExamTimerView.vue'),
      meta: { requiresAuth: true, requiresRole: 'TEACHER' }
    },
    {
      path: '/tests/:id',
      name: 'test-detail',
      component: () => import('../views/TestDetailView.vue'),
      meta: { requiresAuth: true, requiresRole: 'TEACHER' }
    },
    {
      path: '/tests/:id/answers',
      name: 'test-answers',
      component: () => import('../views/TestAnswersView.vue'),
      meta: { requiresAuth: true, requiresRole: 'TEACHER' }
    },
    {
      path: '/tests/:testId/students/:studentId/result',
      name: 'test-student-result',
      component: () => import('../views/TestResultView.vue'),
      meta: { requiresAuth: true, requiresRole: 'TEACHER' }
    },
    {
      path: '/homeworks',
      name: 'homeworks',
      component: () => import('../views/HomeworksView.vue'),
      meta: { requiresAuth: true, requiresRole: 'TEACHER' }
    },
    {
      path: '/lessons',
      name: 'lessons',
      component: () => import('../views/LessonsView.vue'),
      meta: { requiresAuth: true, requiresRole: 'TEACHER' }
    },
    {
      path: '/textbooks',
      name: 'textbooks',
      component: () => import('../views/TextbooksView.vue'),
      meta: { requiresAuth: true, requiresRole: 'TEACHER' }
    },
    {
      path: '/textbooks/:id',
      name: 'textbook-detail',
      component: () => import('../views/TextbookDetailView.vue'),
      meta: { requiresAuth: true, requiresRole: 'TEACHER' }
    },
    {
      path: '/lessons/:id',
      name: 'lesson-detail',
      component: () => import('../views/LessonDetailView.vue'),
      meta: { requiresAuth: true, requiresRole: 'TEACHER' }
    },
    {
      path: '/academies',
      name: 'academies',
      component: () => import('../views/AcademiesView.vue'),
      meta: { requiresAuth: true, requiresRole: 'TEACHER' }
    },
    {
      path: '/academy-classes',
      name: 'academy-classes',
      component: () => import('../views/AcademyClassesView.vue'),
      meta: { requiresAuth: true, requiresRole: 'TEACHER' }
    },
    {
      path: '/admin/teachers',
      name: 'admin-teachers',
      component: () => import('../views/AdminTeachersView.vue'),
      meta: { requiresAuth: true, requiresRole: 'TEACHER', requiresAdmin: true }
    },
    {
      path: '/admin/class-owners',
      name: 'admin-class-owners',
      component: () => import('../views/AdminClassOwnersView.vue'),
      meta: { requiresAuth: true, requiresRole: 'TEACHER', requiresAdmin: true }
    },
    {
      path: '/settings',
      name: 'settings',
      component: () => import('../views/SettingsUiView.vue'),
      meta: { requiresAuth: true }
    },
    {
      path: '/settings/feedback-prompt',
      name: 'feedback-prompt-settings',
      component: () => import('../views/FeedbackPromptSettingsView.vue'),
      meta: { requiresAuth: true, requiresRole: 'TEACHER' }
    },
    {
      path: '/clinics',
      name: 'clinics',
      component: () => import('../views/ClinicsView.vue'),
      meta: { requiresAuth: true, requiresRole: 'TEACHER' }
    },
    {
      path: '/clinics/:id',
      name: 'clinic-detail',
      component: () => import('../views/ClinicDetailView.vue'),
      meta: { requiresAuth: true, requiresRole: 'TEACHER' }
    },
    {
      path: '/student/consent',
      name: 'student-consent',
      component: () => import('../views/StudentConsentView.vue'),
      meta: { requiresAuth: true, requiresRole: 'STUDENT' }
    },
    {
      path: '/student/dashboard',
      name: 'student-dashboard',
      component: () => import('../views/StudentUiView.vue'),
      meta: { requiresAuth: true, requiresRole: 'STUDENT', studentView: 'dashboard' }
    },
    {
      path: '/student/exams',
      name: 'student-exams',
      component: () => import('../views/StudentUiView.vue'),
      meta: { requiresAuth: true, requiresRole: 'STUDENT', studentView: 'exams' }
    },
    {
      path: '/student/tests/:id',
      name: 'student-test-taking',
      component: () => import('../views/StudentUiView.vue'),
      meta: { requiresAuth: true, requiresRole: 'STUDENT', studentView: 'testTaking' }
    },
    {
      path: '/student/tests/:id/result',
      name: 'student-test-result',
      component: () => import('../views/StudentUiView.vue'),
      meta: { requiresAuth: true, requiresRole: 'STUDENT', studentView: 'testResult' }
    },
    {
      path: '/student/daily-feedback',
      name: 'student-daily-feedback',
      component: () => import('../views/StudentUiView.vue'),
      meta: { requiresAuth: true, requiresRole: 'STUDENT', studentView: 'dailyFeedback' }
    },
    {
      path: '/student/notifications',
      name: 'student-notifications',
      component: () => import('../views/StudentNotificationsView.vue'),
      meta: { requiresAuth: true, requiresRole: 'STUDENT' }
    },
    {
      path: '/student/stats',
      name: 'student-stats',
      component: () => import('../views/StudentUiView.vue'),
      meta: { requiresAuth: true, requiresRole: 'STUDENT', studentView: 'stats' }
    },
    {
      path: '/student/more',
      name: 'student-more',
      component: () => import('../views/StudentUiView.vue'),
      meta: { requiresAuth: true, requiresRole: 'STUDENT', studentView: 'more' }
    },
    {
      path: '/student/statistics/tests',
      name: 'student-test-statistics',
      component: () => import('../views/StudentUiView.vue'),
      meta: { requiresAuth: true, requiresRole: 'STUDENT', studentView: 'testStats', studentStatsKind: 'tests' }
    },
    {
      path: '/student/statistics/homework',
      name: 'student-homework-statistics',
      component: () => import('../views/StudentUiView.vue'),
      meta: { requiresAuth: true, requiresRole: 'STUDENT', studentView: 'homeworkStats', studentStatsKind: 'homework' }
    },
    {
      path: '/student/statistics/attendance',
      name: 'student-attendance-statistics',
      component: () => import('../views/StudentUiView.vue'),
      meta: { requiresAuth: true, requiresRole: 'STUDENT', studentView: 'attendanceStats', studentStatsKind: 'attendance' }
    },
    {
      path: '/student/statistics/videos',
      name: 'student-video-statistics',
      component: () => import('../views/StudentUiView.vue'),
      meta: { requiresAuth: true, requiresRole: 'STUDENT', studentView: 'videoStats', studentStatsKind: 'videos' }
    },
    {
      path: '/student/clinic',
      name: 'student-clinic',
      component: () => import('../views/StudentUiView.vue'),
      meta: { requiresAuth: true, requiresRole: 'STUDENT', studentView: 'clinic' }
    },
    {
      path: '/student/videos',
      name: 'student-videos',
      component: () => import('../views/StudentUiView.vue'),
      meta: { requiresAuth: true, requiresRole: 'STUDENT', studentView: 'videos' }
    },
  ],
})

// Navigation guard
router.beforeEach(async (to, from, next) => {
  const requiresAuth = to.meta.requiresAuth !== false
  const requiresRole = to.meta.requiresRole as string | undefined
  const requiresAdmin = to.meta.requiresAdmin === true

  // Student app (Capacitor build) — block teacher-side routes outright. If
  // the URL targets a teacher route, send the user back to login (which on
  // native defaults to the student tab).
  if (isNativeApp() && requiresRole === 'TEACHER') {
    next('/login')
    return
  }
  // Default landing for native: skip the / → /students redirect and go to
  // the student dashboard (or login when unauthenticated).
  if (isNativeApp() && to.path === '/') {
    next('/student/dashboard')
    return
  }

  if (!requiresAuth) {
    next()
    return
  }

  const authStore = useAuthStore()

  try {
    if (!authStore.userId) {
      await authStore.loadCurrentUser()
    }
    if (!authStore.userId) {
      next('/login')
      return
    }

    if (authStore.role === 'STUDENT' && authStore.studentConsentRequired && to.name !== 'student-consent') {
      next('/student/consent')
      return
    }
    if (authStore.role === 'STUDENT' && !authStore.studentConsentRequired && to.name === 'student-consent') {
      next('/student/dashboard')
      return
    }

    if (authStore.role === 'TEACHER') {
      if (authStore.memberships.length === 0) {
        if (to.name !== 'no-academy') {
          next('/no-academy')
          return
        }
      } else {
        await authStore.ensureActiveAcademy()
      }
    }

    if (requiresRole && authStore.role !== requiresRole) {
      next(authStore.role === 'STUDENT' ? '/student/dashboard' : authStore.role === 'GUARDIAN' ? '/guardian' : '/')
      return
    }

    if (requiresAdmin && !authStore.isAdmin) {
      next('/')
      return
    }

    next()
  } catch {
    next('/login')
  }
})

export default router
