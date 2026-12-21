import { createPinia } from 'pinia'
import { flushPromises, mount } from '@vue/test-utils'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { useAuthStore } from '@/stores/auth'
import { smsAPI } from '@/api/sms'
import SmsAccountSettings from './SmsAccountSettings.vue'
import { smsTestStubs } from './smsTestStubs'

vi.mock('@/api/sms', async importOriginal => ({
  ...await importOriginal<typeof import('@/api/sms')>(),
  smsAPI: { getAccount: vi.fn(), getBalance: vi.fn(), saveAccount: vi.fn(), disconnectAccount: vi.fn() },
}))

describe('SmsAccountSettings', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    vi.mocked(smsAPI.getAccount).mockResolvedValue({ data: {
      available: true, connected: true, userId: 'teacher-account', sender: '0212345678', testMode: true,
      apiKey: 'must-never-be-rendered',
    } } as never)
    vi.mocked(smsAPI.getBalance).mockResolvedValue({ data: { smsRemaining: 100, lmsRemaining: 32 } } as never)
    vi.mocked(smsAPI.saveAccount).mockResolvedValue({ data: { available: true, connected: true, userId: 'teacher-account', sender: '0212345678', testMode: true } } as never)
  })

  function setup() {
    const pinia = createPinia()
    const auth = useAuthStore(pinia)
    auth.userId = 10
    auth.activeAcademyId = 1
    const wrapper = mount(SmsAccountSettings, { global: { plugins: [pinia], stubs: smsTestStubs, directives: { loading: () => {} } } })
    return { wrapper, auth }
  }

  it('shows own balance and keeps a stored API key out of the page and input', async () => {
    const { wrapper } = setup()
    await flushPromises()
    expect(wrapper.text()).toContain('SMS 100건 / LMS 32건')
    expect(wrapper.text()).toContain('테스트 모드')
    expect(wrapper.html()).not.toContain('must-never-be-rendered')
    expect(wrapper.get('input[type="password"]').element).toHaveProperty('value', '')
    await wrapper.get('input[type="password"]').setValue('new-api-key')
    await wrapper.get('[data-test="sms-account-save"]').trigger('click')
    await flushPromises()
    expect(smsAPI.saveAccount).toHaveBeenCalledExactlyOnceWith({ userId: 'teacher-account', apiKey: 'new-api-key', sender: '0212345678' })
    expect(wrapper.get('input[type="password"]').element).toHaveProperty('value', '')
  })

  it('clears form secrets immediately when academy changes and ignores an old response', async () => {
    const { wrapper, auth } = setup()
    await flushPromises()
    await wrapper.get('input[type="password"]').setValue('unsaved-secret')
    let resolveOld!: (value: never) => void
    vi.mocked(smsAPI.saveAccount).mockImplementationOnce(() => new Promise(resolve => { resolveOld = resolve }))
    await wrapper.get('[data-test="sms-account-save"]').trigger('click')
    auth.activeAcademyId = 2
    await flushPromises()
    resolveOld({ data: { available: true, connected: true, userId: 'stale-user', sender: '02', testMode: false } } as never)
    await flushPromises()
    expect(wrapper.html()).not.toContain('stale-user')
    expect(wrapper.get('input[type="password"]').element).toHaveProperty('value', '')
  })
})
