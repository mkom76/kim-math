import { flushPromises, mount } from '@vue/test-utils'
import { createPinia, setActivePinia } from 'pinia'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import App from './App.vue'
import { useAuthStore } from '@/stores/auth'

const { getCurrentUser, replace, registerPush, route, state } = vi.hoisted(() => ({
  getCurrentUser: vi.fn(), replace: vi.fn(), registerPush: vi.fn(),
  route: { path: '/student/consent', name: 'student-consent' },
  state: { mode: 'legacy', required: true },
}))
vi.mock('@/api/client', () => ({ authAPI: { getCurrentUser } }))
vi.mock('@/utils/push', () => ({ initPushNotifications: registerPush, unregisterPushToken: vi.fn() }))
vi.mock('@/utils/credentialStore', () => ({ clearCredential: vi.fn() }))
vi.mock('@/composables/useStudentUiMode', async () => {
  const { computed } = await import('vue')
  return { useStudentUiMode: () => ({ mode: computed(() => state.mode) }) }
})
vi.mock('vue-router', () => ({
  RouterView: { template: '<div data-test="view"/>' },
  useRoute: () => route, useRouter: () => ({ replace, push: vi.fn() }),
}))

function mountApp() {
  return mount(App, {
    global: {
      plugins: [createPinia()],
      stubs: {
        RouterView: { template: '<div data-test="view"/>' },
        AcademySwitcher: true,
        StudentClassSwitcher: { template: '<div data-test="class-switcher"/>' },
        StudentBottomNav: { template: '<nav data-test="legacy-nav"/>' },
        StudentBottomNavV2: { template: '<nav data-test="v2-nav"/>' },
        ElContainer: { template: '<div><slot/></div>' },
        ElMain: { template: '<main><slot/></main>' },
        ElHeader: true, ElDrawer: true,
        ElButton: true, ElIcon: true, ElMenu: true, ElMenuItem: true, ElDivider: true,
        Timer: true, User: true, Document: true, Notebook: true, Collection: true,
        Calendar: true, MagicStick: true, OfficeBuilding: true, Grid: true,
        UserFilled: true, Avatar: true, Setting: true,
      },
    },
  })
}

describe('student consent app shell', () => {
  beforeEach(() => {
    setActivePinia(createPinia())
    getCurrentUser.mockReset().mockImplementation(() => Promise.resolve({ data: {
      userId: 1, role: 'STUDENT', studentConsentRequired: state.required,
    } }))
    replace.mockReset().mockResolvedValue(undefined)
    registerPush.mockReset().mockResolvedValue(undefined)
    state.mode = 'legacy'
    state.required = true
    route.path = '/student/consent'
    route.name = 'student-consent'
  })

  it.each(['legacy', 'v2'])('hides navigation, class switching and push registration in the %s gate', async mode => {
    state.mode = mode
    const wrapper = mountApp()
    await flushPromises()
    expect(wrapper.find('[data-test="legacy-nav"]').exists()).toBe(false)
    expect(wrapper.find('[data-test="v2-nav"]').exists()).toBe(false)
    expect(wrapper.find('[data-test="class-switcher"]').exists()).toBe(false)
    expect(registerPush).not.toHaveBeenCalled()
    wrapper.unmount()
  })

  it('registers push only after current policy is accepted', async () => {
    state.required = false
    route.path = '/student/dashboard'
    route.name = 'student-dashboard'
    const wrapper = mountApp()
    await flushPromises()
    expect(registerPush).toHaveBeenCalledOnce()
    expect(wrapper.find('[data-test="legacy-nav"]').exists()).toBe(true)
    wrapper.unmount()
  })

  it('opens the gate and hides stale student navigation on a server policy error', async () => {
    state.required = false
    route.path = '/student/dashboard'
    route.name = 'student-dashboard'
    const wrapper = mountApp()
    await flushPromises()
    expect(wrapper.find('[data-test="legacy-nav"]').exists()).toBe(true)
    window.dispatchEvent(new Event('student-consent-required'))
    await flushPromises()
    expect(useAuthStore().studentConsentRequired).toBe(true)
    expect(replace).toHaveBeenCalledExactlyOnceWith('/student/consent')
    expect(wrapper.find('[data-test="legacy-nav"]').exists()).toBe(false)
    expect(wrapper.find('[data-test="class-switcher"]').exists()).toBe(false)
    wrapper.unmount()
  })
})
