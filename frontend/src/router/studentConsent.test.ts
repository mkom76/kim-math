import { beforeEach, describe, expect, it, vi } from 'vitest'

const { auth, native } = vi.hoisted(() => ({
  auth: {
    userId: 1 as number | null,
    role: 'STUDENT' as 'STUDENT' | 'TEACHER' | 'GUARDIAN' | null,
    studentConsentRequired: true,
    memberships: [{ academyId: 1 }],
    isAdmin: true,
    loadCurrentUser: vi.fn(), ensureActiveAcademy: vi.fn(),
  },
  native: { enabled: false },
}))
vi.mock('@/stores/auth', () => ({ useAuthStore: () => auth }))
vi.mock('@/utils/platform', () => ({ isNativeApp: () => native.enabled }))
vi.mock('vue-router', async importOriginal => {
  const actual = await importOriginal<typeof import('vue-router')>()
  return { ...actual, createWebHistory: actual.createMemoryHistory }
})
// Only guard behavior is in scope; don't execute unrelated view imports.
vi.mock('@/views/StudentUiView.vue', () => ({ default: {} }))
vi.mock('@/views/StudentConsentView.vue', () => ({ default: {} }))
vi.mock('@/views/SettingsUiView.vue', () => ({ default: {} }))
vi.mock('@/views/StudentsView.vue', () => ({ default: {} }))
vi.mock('@/views/GuardianDashboardView.vue', () => ({ default: {} }))
vi.mock('@/views/LoginView.vue', () => ({ default: {} }))
vi.mock('@/views/PrivacyPolicyView.vue', () => ({ default: {} }))
vi.mock('@/views/HandwrittenSolutionView.vue', () => ({ default: {} }))
import router from './index'

describe('student consent navigation', () => {
  beforeEach(async () => {
    auth.userId = 1
    auth.role = 'STUDENT'
    auth.studentConsentRequired = true
    auth.loadCurrentUser.mockReset()
    auth.ensureActiveAcademy.mockReset().mockResolvedValue(undefined)
    native.enabled = false
    await router.replace('/login')
  })

  it.each(['/student/dashboard', '/student/exams', '/student/solution-notebook', '/settings', '/students'])('gates %s before student service navigation', async path => {
    await router.push(path)
    expect(router.currentRoute.value.path).toBe('/student/consent')
  })

  it('does not redirect the consent route back to itself', async () => {
    await router.push('/student/consent')
    expect(router.currentRoute.value.name).toBe('student-consent')
  })

  it('allows reading the public privacy policy while consent is pending', async () => {
    await router.push('/privacy')
    expect(router.currentRoute.value.path).toBe('/privacy')
  })

  it('leaves a completed consent gate for the student dashboard', async () => {
    auth.studentConsentRequired = false
    await router.push('/student/consent')
    expect(router.currentRoute.value.path).toBe('/student/dashboard')
  })

  it.each(['TEACHER', 'GUARDIAN'] as const)('does not apply the student gate to %s', async role => {
    auth.role = role
    await router.push(role === 'TEACHER' ? '/students' : '/guardian')
    expect(router.currentRoute.value.path).toBe(role === 'TEACHER' ? '/students' : '/guardian')
  })

  it('requires an authenticated student for the consent route', async () => {
    auth.userId = null
    auth.role = null
    await router.push('/student/consent')
    expect(router.currentRoute.value.path).toBe('/login')
    expect(auth.loadCurrentUser).toHaveBeenCalledOnce()
  })

  it('opens the photo Q&A route after student consent is complete', async () => {
    auth.studentConsentRequired = false
    await router.push('/student/solution-notebook')
    expect(router.currentRoute.value.name).toBe('student-solution-notebook')
  })

  it.each(['/student/solution-notebook', '/solution-notebook', '/tests'])('does not grant guardians access to %s', async path => {
    auth.role = 'GUARDIAN'
    await router.push(path)
    expect(router.currentRoute.value.path).toBe('/guardian')
  })
})
