import { flushPromises, mount } from '@vue/test-utils'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { ElMessage } from 'element-plus'
import { kakaoUnlinkAPI, operatorGuardianPrivacyAPI, type KakaoUnlinkJob } from '@/api/client'
import KakaoUnlinkDialog from './KakaoUnlinkDialog.vue'

vi.mock('@/api/client', () => ({ kakaoUnlinkAPI: { getJobs: vi.fn(), retry: vi.fn() }, operatorGuardianPrivacyAPI: { getJobs: vi.fn(), retry: vi.fn() } }))
vi.mock('element-plus', () => ({ ElMessage: { success: vi.fn() } }))
const job: KakaoUnlinkJob = { id: 12, createdAt: '2026-10-11T10:00:00', attempts: 0, lastFailure: null }
const dialogStub = {
  name: 'ElDialog', props: ['modelValue', 'showClose', 'closeOnClickModal', 'closeOnPressEscape'],
  template: '<section v-if="modelValue"><slot/><slot name="footer"/></section>',
}

function mountDialog(visible = true, operator = false) {
  return mount(KakaoUnlinkDialog, {
    props: { visible, operator },
    global: {
      directives: { loading: {} },
      stubs: {
        ElDialog: dialogStub,
        ElAlert: { template: '<p><slot/></p>' },
        ElButton: { props: ['disabled', 'loading'], template: '<button :disabled="disabled || loading"><slot/></button>' },
        ElInput: {
          props: ['modelValue', 'disabled'], emits: ['update:modelValue'],
          template: '<input :value="modelValue" :disabled="disabled" @input="$emit(\'update:modelValue\', $event.target.value)"/>',
        },
      },
    },
  })
}

type Wrapper = ReturnType<typeof mountDialog>
async function confirm(wrapper: Wrapper) {
  await wrapper.get('[data-test="select-unlink-12"]').trigger('click')
  await wrapper.get('[data-test="unlink-confirmation"]').setValue('12')
}
function deferred<T>() {
  let resolve!: (value: T) => void
  const promise = new Promise<T>(resolvePromise => { resolve = resolvePromise })
  return { promise, resolve }
}

describe('KakaoUnlinkDialog manual execution', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    vi.mocked(kakaoUnlinkAPI.getJobs).mockResolvedValue({ data: [{ ...job }] } as never)
    vi.mocked(kakaoUnlinkAPI.retry).mockResolvedValue({ data: { jobId: 12, completed: true, lastFailure: null } } as never)
  })

  it('does not fetch or run anything until opened and never retries automatically', async () => {
    const wrapper = mountDialog(false)
    await flushPromises()
    expect(kakaoUnlinkAPI.getJobs).not.toHaveBeenCalled()
    await wrapper.setProps({ visible: true })
    await flushPromises()
    expect(kakaoUnlinkAPI.getJobs).toHaveBeenCalledOnce()
    expect(wrapper.text()).toContain('자동 실행하지 않으며')
    expect(wrapper.text()).toContain('작업 #12')
    expect(kakaoUnlinkAPI.retry).not.toHaveBeenCalled()
  })

  it('routes designated operator requests exclusively through the global endpoint', async () => {
    vi.mocked(operatorGuardianPrivacyAPI.getJobs).mockResolvedValue({ data: [job] } as never)
    vi.mocked(operatorGuardianPrivacyAPI.retry).mockResolvedValue({ data: { jobId: 12, completed: true, lastFailure: null } } as never)
    const wrapper = mountDialog(true, true)
    await flushPromises()
    expect(operatorGuardianPrivacyAPI.getJobs).toHaveBeenCalledOnce()
    expect(kakaoUnlinkAPI.getJobs).not.toHaveBeenCalled()
    await confirm(wrapper)
    await wrapper.get('[data-test="retry-unlink"]').trigger('click')
    await flushPromises()
    expect(operatorGuardianPrivacyAPI.retry).toHaveBeenCalledExactlyOnceWith(12, 12)
    expect(kakaoUnlinkAPI.retry).not.toHaveBeenCalled()
  })

  it('requires exact task ID confirmation before issuing the individual retry contract', async () => {
    const wrapper = mountDialog()
    await flushPromises()
    await wrapper.get('[data-test="select-unlink-12"]').trigger('click')
    expect(wrapper.get('[data-test="retry-unlink"]').attributes('disabled')).toBeDefined()
    await wrapper.get('[data-test="unlink-confirmation"]').setValue('012')
    expect(wrapper.get('[data-test="retry-unlink"]').attributes('disabled')).toBeDefined()
    await wrapper.get('[data-test="unlink-confirmation"]').setValue('13')
    expect(wrapper.get('[data-test="retry-unlink"]').attributes('disabled')).toBeDefined()
    await wrapper.get('[data-test="unlink-confirmation"]').setValue('12')
    vi.mocked(kakaoUnlinkAPI.getJobs).mockResolvedValueOnce({ data: [] } as never)
    await wrapper.get('[data-test="retry-unlink"]').trigger('click')
    await flushPromises()
    expect(kakaoUnlinkAPI.retry).toHaveBeenCalledExactlyOnceWith(12, 12)
    expect(ElMessage.success).toHaveBeenCalledWith('카카오 연결 해제가 완료되었습니다.')
    expect(kakaoUnlinkAPI.getJobs).toHaveBeenCalledTimes(2)
    expect(wrapper.get('[data-test="unlink-empty"]').text()).toContain('대기 중인 작업이 없습니다')
  })

  it.each([
    ['NOT_CONFIGURED', '어드민 키를 확인해야 합니다'],
    ['LIVE_IDENTITY', '현재 사용하는 계정 연결이 있어 해제하지 않았습니다'],
    ['REMOTE_FAILURE', '완료하지 못했습니다'],
  ])('keeps unsuccessful %s jobs visible and never reports success', async (code, message) => {
    vi.mocked(kakaoUnlinkAPI.retry).mockResolvedValue({ data: { jobId: 12, completed: false, lastFailure: code } } as never)
    const wrapper = mountDialog()
    await flushPromises()
    await confirm(wrapper)
    vi.mocked(kakaoUnlinkAPI.getJobs).mockResolvedValueOnce({ data: [{ ...job, attempts: 1, lastFailure: code }] } as never)
    await wrapper.get('[data-test="retry-unlink"]').trigger('click')
    await flushPromises()
    expect(wrapper.get('[data-test="unlink-error"]').text()).toContain(message)
    expect(wrapper.get('[data-test="unlink-job-12"]').text()).toContain('실행 1회')
    expect(ElMessage.success).not.toHaveBeenCalled()
    expect(wrapper.get('[data-test="unlink-confirmation"]').element).toHaveProperty('value', '')
    expect(wrapper.get('[data-test="retry-unlink"]').attributes('disabled')).toBeDefined()
  })

  it('requires reconfirmation after transport failure and retains a safe error message', async () => {
    vi.mocked(kakaoUnlinkAPI.retry).mockRejectedValue({ response: { data: { message: 'sensitive provider detail' } } })
    const wrapper = mountDialog()
    await flushPromises()
    await confirm(wrapper)
    await wrapper.get('[data-test="retry-unlink"]').trigger('click')
    await flushPromises()
    expect(wrapper.get('[data-test="unlink-error"]').text()).toContain('완료하지 못했습니다')
    expect(wrapper.text()).not.toContain('sensitive provider detail')
    expect(ElMessage.success).not.toHaveBeenCalled()
    expect(wrapper.get('[data-test="retry-unlink"]').attributes('disabled')).toBeDefined()
  })

  it('prevents closing, refresh and duplicate execution while a request is pending', async () => {
    const pending = deferred<unknown>()
    vi.mocked(kakaoUnlinkAPI.retry).mockReturnValue(pending.promise as never)
    const wrapper = mountDialog()
    await flushPromises()
    await confirm(wrapper)
    await wrapper.get('[data-test="retry-unlink"]').trigger('click')
    await wrapper.get('[data-test="retry-unlink"]').trigger('click')
    await wrapper.get('[data-test="refresh-unlinks"]').trigger('click')
    await wrapper.get('[data-test="close-unlinks"]').trigger('click')
    wrapper.findComponent({ name: 'ElDialog' }).vm.$emit('update:modelValue', false)
    expect(wrapper.findComponent({ name: 'ElDialog' }).props()).toMatchObject({ showClose: false, closeOnClickModal: false, closeOnPressEscape: false })
    expect(kakaoUnlinkAPI.retry).toHaveBeenCalledOnce()
    expect(kakaoUnlinkAPI.getJobs).toHaveBeenCalledOnce()
    expect(wrapper.emitted('update:visible')).toBeUndefined()
    pending.resolve({ data: { jobId: 12, completed: false, lastFailure: 'NOT_CONFIGURED' } })
    await flushPromises()
    expect(wrapper.get('[data-test="close-unlinks"]').attributes('disabled')).toBeUndefined()
  })

  it('ignores an old list response after close and reopening', async () => {
    const pending = deferred<unknown>()
    vi.mocked(kakaoUnlinkAPI.getJobs).mockReturnValueOnce(pending.promise as never)
    const wrapper = mountDialog()
    await wrapper.setProps({ visible: false })
    vi.mocked(kakaoUnlinkAPI.getJobs).mockResolvedValueOnce({ data: [{ ...job, id: 13 }] } as never)
    await wrapper.setProps({ visible: true })
    await flushPromises()
    pending.resolve({ data: [{ ...job }] })
    await flushPromises()
    expect(wrapper.find('[data-test="unlink-job-13"]').exists()).toBe(true)
    expect(wrapper.find('[data-test="unlink-job-12"]').exists()).toBe(false)
  })

  it('rejects a mismatched completed job response instead of displaying success', async () => {
    vi.mocked(kakaoUnlinkAPI.retry).mockResolvedValue({ data: { jobId: 13, completed: true, lastFailure: null } } as never)
    const wrapper = mountDialog()
    await flushPromises()
    await confirm(wrapper)
    await wrapper.get('[data-test="retry-unlink"]').trigger('click')
    await flushPromises()
    expect(wrapper.get('[data-test="unlink-error"]').text()).toContain('요청한 작업과 응답이 다릅니다')
    expect(ElMessage.success).not.toHaveBeenCalled()
    expect(wrapper.find('[data-test="unlink-job-12"]').exists()).toBe(true)
  })

  it('does not show provider identifiers or raw failure text from queue entries', async () => {
    vi.mocked(kakaoUnlinkAPI.getJobs).mockResolvedValueOnce({ data: [{ ...job, lastFailure: 'private-detail', subject: 'sensitive-subject' }] } as never)
    const wrapper = mountDialog()
    await flushPromises()
    expect(wrapper.text()).not.toContain('sensitive-subject')
    expect(wrapper.text()).not.toContain('private-detail')
  })
})
