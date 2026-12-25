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
      available: true, connected: true, userId: 'teacher-account', sender: '0212345678',
      apiKey: 'must-never-be-rendered', apiSecret: 'secret-must-never-be-rendered',
    } } as never)
    vi.mocked(smsAPI.getBalance).mockResolvedValue({ data: { balance: 1500, point: 300, smsPrice: 18, lmsPrice: 45, smsRemaining: 100, lmsRemaining: 40 } } as never)
    vi.mocked(smsAPI.saveAccount).mockResolvedValue({ data: { available: true, connected: true, userId: 'teacher-account', sender: '0212345678' } } as never)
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
    expect(wrapper.text()).toContain('SMS 100건 / LMS 40건')
    expect(wrapper.find('[data-test="sms-self-preview"]').exists()).toBe(false)
    expect(wrapper.get('[data-test="sms-direct"]').text()).toBe('수신번호 직접 입력')
    expect(wrapper.html()).not.toContain('must-never-be-rendered')
    for (const input of wrapper.findAll('input[type="password"]')) expect(input.element).toHaveProperty('value', '')
    const inputs = wrapper.findAll('input[type="password"]')
    expect(inputs).toHaveLength(2)
    expect(wrapper.text()).toContain('포인트 300P')
    await inputs[0]!.setValue('new-api-key')
    expect(wrapper.get('[data-test="sms-account-save"]').attributes('disabled')).toBeDefined()
    await inputs[1]!.setValue('new-api-secret')
    await wrapper.get('[data-test="sms-account-save"]').trigger('click')
    await flushPromises()
    expect(smsAPI.saveAccount).toHaveBeenCalledExactlyOnceWith({ apiSecret: 'new-api-secret', apiKey: 'new-api-key', sender: '0212345678' })
    for (const input of wrapper.findAll('input[type="password"]')) expect(input.element).toHaveProperty('value', '')
  })

  it.each([
    ['솔라피 발신번호 조회 거절 (HTTP 403) senderid:read 권한을 확인해 주세요.', true],
    ['발신번호 승인 대기 중입니다 (PENDING). 솔라피에서 ARS 인증, 명의 확인과 서류 심사 상태를 확인해 주세요.', false],
  ] as const)('clears credentials and opens permission help only for auth failures — %s', async (issue, showPermissions) => {
    vi.mocked(smsAPI.getAccount).mockResolvedValueOnce({ data: { available: true, connected: false } } as never)
    vi.mocked(smsAPI.saveAccount).mockRejectedValueOnce({ response: { data: { message: issue } } })
    const { wrapper } = setup()
    await flushPromises()
    const inputs = wrapper.findAll('input')
    await inputs[0]!.setValue('my-private-key')
    await inputs[1]!.setValue('my-private-secret')
    await inputs[2]!.setValue('01012345678')
    await wrapper.get('[data-test="sms-account-save"]').trigger('click')
    await flushPromises()
    expect(wrapper.text()).toContain(issue)
    expect(wrapper.get('details').element.open).toBe(showPermissions)
    expect(wrapper.get('a[href="https://console.solapi.com/senderids"]').text()).toContain('상태 확인')
    expect(wrapper.get('details').text()).toContain('cash:read')
    expect(wrapper.get('details').text()).toContain('pricing:read')
    expect(wrapper.get('details').text()).toContain('message:send-lms')
    for (const input of wrapper.findAll('input[type="password"]')) expect(input.element).toHaveProperty('value', '')
  })

  it('allows assistant credentials without exposing direct recipient entry', async () => {
    const { wrapper, auth } = setup()
    auth.activeRole = 'ASSISTANT'
    await flushPromises()
    expect(wrapper.text()).toContain('배정된 반의 대표 보호자')
    expect(wrapper.find('[data-test="sms-direct"]').exists()).toBe(false)
    expect(wrapper.findAll('input[type="password"]')).toHaveLength(2)
    expect(wrapper.find('[data-test="sms-account-save"]').exists()).toBe(true)
    expect(wrapper.text()).toContain('포인트 300P')
  })

  it('clears form secrets immediately when academy changes and ignores an old response', async () => {
    const { wrapper, auth } = setup()
    await flushPromises()
    for (const input of wrapper.findAll('input[type="password"]')) await input.setValue('unsaved-secret')
    let resolveOld!: (value: never) => void
    vi.mocked(smsAPI.saveAccount).mockImplementationOnce(() => new Promise(resolve => { resolveOld = resolve }))
    await wrapper.get('[data-test="sms-account-save"]').trigger('click')
    auth.activeAcademyId = 2
    await flushPromises()
    resolveOld({ data: { available: true, connected: true, userId: 'stale-user', sender: '02', testMode: false } } as never)
    await flushPromises()
    expect(wrapper.html()).not.toContain('stale-user')
    for (const input of wrapper.findAll('input[type="password"]')) expect(input.element).toHaveProperty('value', '')
  })
})
