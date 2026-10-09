import { createPinia } from 'pinia'
import { mount } from '@vue/test-utils'
import { beforeEach, describe, expect, it, vi } from 'vitest'

import { useAuthStore } from '@/stores/auth'
import SettingsView from './SettingsView.vue'

const push = vi.fn()

vi.mock('vue-router', () => ({
  useRouter: () => ({ push, replace: vi.fn() }),
  useRoute: () => ({ query: {} }),
}))

vi.mock('@/api/client', () => ({
  authAPI: {
    changePin: vi.fn(),
    getKakaoStatus: vi.fn().mockResolvedValue({ data: { linked: false } }),
  },
}))

const slotStub = { template: '<div><slot name="header"/><slot/></div>' }

function mountAs(role: 'STUDENT' | 'TEACHER' | 'GUARDIAN') {
  const pinia = createPinia()
  const authStore = useAuthStore(pinia)
  authStore.role = role

  return mount(SettingsView, {
    global: {
      plugins: [pinia],
      stubs: {
        ElCard: slotStub,
        ElIcon: slotStub,
        ElForm: slotStub,
        ElFormItem: slotStub,
        ElInput: true,
        ElButton: slotStub,
        ElAlert: slotStub,
        ElTag: true,
        GuardianInviteCard: true,
        Setting: true,
        MagicStick: true,
        ArrowRight: true,
        Lock: true,
      },
      directives: { loading: () => {} },
    },
  })
}

describe('SettingsView', () => {
  beforeEach(() => push.mockClear())

  it('hides AI feedback prompt settings from students', () => {
    const wrapper = mountAs('STUDENT')

    expect(wrapper.find('[data-test="feedback-prompt-settings"]').exists()).toBe(false)
    expect(wrapper.text()).not.toContain('AI 피드백 프롬프트 설정')
  })

  it('shows AI feedback prompt settings to teachers', () => {
    const wrapper = mountAs('TEACHER')

    expect(wrapper.find('[data-test="feedback-prompt-settings"]').exists()).toBe(true)
    expect(wrapper.text()).toContain('AI 피드백 프롬프트 설정')
  })

  it('does not offer PIN or teacher account settings to guardians', () => {
    const wrapper = mountAs('GUARDIAN')
    expect(wrapper.text()).not.toContain('PIN 변경')
    expect(wrapper.text()).not.toContain('카카오 계정 연결')
    expect(wrapper.find('[data-test="feedback-prompt-settings"]').exists()).toBe(false)
    expect(wrapper.text()).toContain('개인정보처리방침')
  })
})
