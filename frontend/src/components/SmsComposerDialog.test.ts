import { createPinia } from 'pinia'
import { flushPromises, mount } from '@vue/test-utils'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { useAuthStore } from '@/stores/auth'
import { smsAPI, type SmsBatch } from '@/api/sms'
import SmsComposerDialog from './SmsComposerDialog.vue'
import { smsTestStubs } from './smsTestStubs'

vi.mock('vue-router', () => ({ useRouter: () => ({ push: vi.fn() }) }))
vi.mock('@/api/sms', async importOriginal => ({
  ...await importOriginal<typeof import('@/api/sms')>(),
  smsAPI: { getAccount: vi.fn(), getBalance: vi.fn(), preview: vi.fn(), send: vi.fn(), getBatch: vi.fn(), refresh: vi.fn() },
}))

const draft: SmsBatch = {
  id: 41, status: 'DRAFT', purpose: 'GENERAL', messageType: 'LMS', testMode: false,
  sender: '0212345678', createdAt: '2026-10-17T12:00:00',
  recipients: [{ studentId: 3, studentName: '김학생', phone: '01012345678', text: '학원 안내입니다.' }],
  skipped: [{ studentId: 4, studentName: '이학생', reason: '학부모 번호 없음' }],
}

describe('SmsComposerDialog', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    vi.mocked(smsAPI.getAccount).mockResolvedValue({ data: { available: true, connected: true, userId: 'teacher', sender: '0212345678' } } as never)
    vi.mocked(smsAPI.getBalance).mockResolvedValue({ data: { balance: 1500, point: 300, smsPrice: 18, lmsPrice: 45, smsRemaining: 100, lmsRemaining: 40 } } as never)
    vi.mocked(smsAPI.preview).mockResolvedValue({ data: draft } as never)
    vi.mocked(smsAPI.send).mockResolvedValue({ data: { ...draft, status: 'ACCEPTED', providerMessageId: 'provider-1' } } as never)
  })

  async function setup(direct = false, assistantClassId?: number) {
    const pinia = createPinia()
    const auth = useAuthStore(pinia)
    auth.userId = 10
    if (assistantClassId) auth.activeRole = 'ASSISTANT'
    auth.activeAcademyId = 1
    const wrapper = mount(SmsComposerDialog, {
      props: { visible: true, studentIds: [3, 4], direct, assistantClassId },
      global: { plugins: [pinia], stubs: smsTestStubs, directives: { loading: () => {} } },
    })
    await flushPromises()
    return { wrapper, auth }
  }

  it('shows the selected class payer and charge without accessing personal credentials or balances', async () => {
    vi.mocked(smsAPI.preview).mockResolvedValue({ data: {
      ...draft, assistantClassId: 11, billing: { ownerName: '김수학', className: '심화반', estimatedCost: 45 },
    } } as never)
    const { wrapper } = await setup(false, 11)
    await wrapper.get('[data-test="sms-message"]').setValue('수업 안내')
    await wrapper.get('[data-test="sms-preview"]').trigger('click')
    await flushPromises()
    expect(smsAPI.preview).toHaveBeenCalledExactlyOnceWith({ requestId: expect.any(String), studentIds: [3, 4],
      assistantClassId: 11, purpose: 'GENERAL', message: '수업 안내' })
    expect(wrapper.text()).toContain('심화반 · 김수학 선생님 계정')
    expect(wrapper.text()).toContain('예상 차감액 45원')
    await wrapper.get('[data-test="sms-send"]').trigger('click')
    await flushPromises()
    expect(smsAPI.send).toHaveBeenCalledExactlyOnceWith(41)
    expect(smsAPI.getAccount).not.toHaveBeenCalled()
    expect(smsAPI.getBalance).not.toHaveBeenCalled()
  })

  it('previews server counts and requires a separate click to send the saved batch', async () => {
    const { wrapper } = await setup()
    await wrapper.get('[data-test="sms-message"]').setValue('학원 안내입니다.')
    await wrapper.get('[data-test="sms-preview"]').trigger('click')
    await flushPromises()
    expect(smsAPI.preview).toHaveBeenCalledExactlyOnceWith({ requestId: expect.any(String), studentIds: [3, 4], purpose: 'GENERAL', message: '학원 안내입니다.' })
    expect(smsAPI.send).not.toHaveBeenCalled()
    expect(wrapper.text()).toContain('LMS 1건')
    expect(wrapper.text()).toContain('예상 차감액 45원')
    expect(wrapper.text()).toContain('이학생: 학부모 번호 없음')
    await wrapper.get('[data-test="sms-send"]').trigger('click')
    await flushPromises()
    expect(smsAPI.send).toHaveBeenCalledExactlyOnceWith(41)
    expect(wrapper.text()).toContain('발송 접수')
    expect(wrapper.text()).toContain('수신 완료를 뜻하지 않습니다')
    expect(wrapper.find('[data-test="sms-send"]').exists()).toBe(false)
    await wrapper.findAll('button').find(button => button.text() === '새 문자 작성')!.trigger('click')
    await wrapper.get('[data-test="sms-message"]').setValue('다음 수업 안내입니다.')
    await wrapper.get('[data-test="sms-preview"]').trigger('click')
    await flushPromises()
    const requests = vi.mocked(smsAPI.preview).mock.calls
    expect(requests).toHaveLength(2)
    expect(requests[0]?.[0].requestId).not.toBe(requests[1]?.[0].requestId)
    expect(requests[1]?.[0].message).toBe('다음 수업 안내입니다.')
    expect(smsAPI.send).toHaveBeenCalledOnce()
  })

  it('normalizes and deduplicates manual numbers independently of student selection', async () => {
    const manual = { ...draft, purpose: 'DIRECT', messageType: 'SMS', recipients: [
      { studentId: null, studentName: '직접 입력', phone: '010-****-0001', text: '직접 입력 안내' },
      { studentId: null, studentName: '직접 입력', phone: '010-****-0002', text: '직접 입력 안내' },
    ], skipped: [] }
    vi.mocked(smsAPI.preview).mockResolvedValue({ data: manual } as never)
    const { wrapper } = await setup(true)
    await wrapper.get('[data-test="sms-message"]').setValue('직접 입력 안내')
    expect(wrapper.get('[data-test="sms-preview"]').attributes('disabled')).toBeDefined()
    await wrapper.get('[data-test="sms-phones"]').setValue('010-123, 01012340002')
    expect(wrapper.get('[data-test="sms-preview"]').attributes('disabled')).toBeDefined()
    await wrapper.get('[data-test="sms-phones"]').setValue('010-1234-0001, +82 10 1234 0001, 01012340002')
    expect(wrapper.text()).toContain('수신번호 2개 · 중복 1개 제외')
    await wrapper.get('[data-test="sms-preview"]').trigger('click')
    await flushPromises()
    expect(smsAPI.preview).toHaveBeenCalledExactlyOnceWith({
      requestId: expect.any(String), phones: ['01012340001', '01012340002'], purpose: 'DIRECT', message: '직접 입력 안내',
    })
    expect(wrapper.text()).toContain('예상 차감액 36원')
    expect(smsAPI.send).not.toHaveBeenCalled()
    await wrapper.findAll('button').find(button => button.text() === '번호·내용 수정')!.trigger('click')
    await wrapper.get('[data-test="sms-phones"]').setValue('01012340001')
    await wrapper.get('[data-test="sms-preview"]').trigger('click')
    await flushPromises()
    const requests = vi.mocked(smsAPI.preview).mock.calls
    expect(requests[0]?.[0].requestId).not.toBe(requests[1]?.[0].requestId)
    expect(smsAPI.send).not.toHaveBeenCalled()
  })

  it('shows why no primary number is eligible and prevents an empty send', async () => {
    vi.mocked(smsAPI.preview).mockResolvedValueOnce({ data: { ...draft, recipients: [],
      skipped: [{ studentId: 3, studentName: '학생', reason: '대표 보호자 문자 수신 꺼짐' }] } } as never)
    const { wrapper } = await setup()
    await wrapper.get('[data-test="sms-message"]').setValue('수업 안내')
    await wrapper.get('[data-test="sms-preview"]').trigger('click')
    await flushPromises()
    expect(wrapper.text()).toContain('대표 보호자 문자 수신 꺼짐')
    expect(wrapper.get('[data-test="sms-send"]').attributes('disabled')).toBeDefined()
    expect(smsAPI.send).not.toHaveBeenCalled()
  })

  it('keeps the failed-send batch and checks its state without submitting a second send', async () => {
    vi.mocked(smsAPI.send).mockRejectedValue(new Error('timeout'))
    vi.mocked(smsAPI.getBatch).mockResolvedValue({ data: { ...draft, status: 'UNKNOWN' } } as never)
    const { wrapper } = await setup()
    await wrapper.get('[data-test="sms-message"]').setValue('학원 안내입니다.')
    await wrapper.get('[data-test="sms-preview"]').trigger('click')
    await flushPromises()
    await wrapper.get('[data-test="sms-send"]').trigger('click')
    await flushPromises()
    expect(wrapper.find('[data-test="sms-send"]').exists()).toBe(false)
    await wrapper.setProps({ visible: false })
    await wrapper.setProps({ visible: true })
    await flushPromises()
    expect(wrapper.text()).toContain('내역 #41')
    expect(wrapper.find('[data-test="sms-send"]').exists()).toBe(false)
    await wrapper.get('[data-test="sms-status-check"]').trigger('click')
    await flushPromises()
    expect(smsAPI.getBatch).toHaveBeenCalledExactlyOnceWith(41)
    expect(smsAPI.send).toHaveBeenCalledOnce()
    expect(wrapper.text()).toContain('접수 여부 확인 필요')
  })

  it('reuses the preview request ID after a failed response and clears on academy change', async () => {
    vi.mocked(smsAPI.preview).mockRejectedValueOnce(new Error('timeout')).mockResolvedValueOnce({ data: draft } as never)
    const { wrapper, auth } = await setup()
    await wrapper.get('[data-test="sms-message"]').setValue('학원 안내입니다.')
    await wrapper.get('[data-test="sms-preview"]').trigger('click')
    await flushPromises()
    await wrapper.get('[data-test="sms-preview"]').trigger('click')
    await flushPromises()
    const calls = vi.mocked(smsAPI.preview).mock.calls
    expect(calls[0]?.[0].requestId).toBe(calls[1]?.[0].requestId)
    auth.activeAcademyId = 2
    await flushPromises()
    expect(wrapper.emitted('update:visible')?.at(-1)).toEqual([false])
    expect(wrapper.text()).not.toContain('내역 #41')
  })
})
