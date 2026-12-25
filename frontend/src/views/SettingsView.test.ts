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

function mountAs(role: 'STUDENT' | 'TEACHER' | 'GUARDIAN', operator = false, staffRole: 'TEACHER' | 'ACADEMY_ADMIN' | 'ASSISTANT' = 'TEACHER') {
  const pinia = createPinia()
  const authStore = useAuthStore(pinia)
  authStore.role = role
  if (role === 'TEACHER') authStore.activeRole = staffRole
  authStore.guardianPrivacyOperator = operator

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
        SmsAccountSettings: true,
        GuardianInviteCard: true,
        OperatorGuardianPrivacyDialog: true,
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

  it('limits personal SMS connections to teachers and administrators', () => {
    expect(mountAs('TEACHER', false, 'ASSISTANT').findComponent({ name: 'SmsAccountSettings' }).exists()).toBe(false)
    for (const role of ['TEACHER', 'ACADEMY_ADMIN'] as const) {
      expect(mountAs('TEACHER', false, role).findComponent({ name: 'SmsAccountSettings' }).exists()).toBe(true)
    }
    expect(mountAs('STUDENT').findComponent({ name: 'SmsAccountSettings' }).exists()).toBe(false)
    expect(mountAs('GUARDIAN').findComponent({ name: 'SmsAccountSettings' }).exists()).toBe(false)
  })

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
    expect(wrapper.text()).not.toContain('Q&A')
    expect(wrapper.find('[data-test="feedback-prompt-settings"]').exists()).toBe(false)
    expect(wrapper.text()).toContain('개인정보처리방침')
  })

  it('does not offer global guardian management merely because the viewer is a teacher or academy admin', () => {
    const wrapper = mountAs('TEACHER')
    expect(wrapper.find('[data-test="guardian-privacy-operator"]').exists()).toBe(false)
  })

  it('offers global guardian management only to designated teacher operators', async () => {
    const wrapper = mountAs('TEACHER', true)
    expect(wrapper.find('[data-test="guardian-privacy-operator"]').exists()).toBe(true)
    await wrapper.get('[data-test="open-guardian-privacy"]').trigger('click')
    expect(wrapper.findComponent({ name: 'OperatorGuardianPrivacyDialog' }).attributes('visible')).toBe('true')
  })

  it.each(['STUDENT', 'GUARDIAN'] as const)('does not trust a stale operator flag for %s', role => {
    const wrapper = mountAs(role, true)
    expect(wrapper.find('[data-test="guardian-privacy-operator"]').exists()).toBe(false)
  })
})
