import { flushPromises, mount } from '@vue/test-utils'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import GuardianSignupView from './GuardianSignupView.vue'

const { status, complete, loadCurrentUser, replace, errorMessage } = vi.hoisted(() => ({
  status: vi.fn(), complete: vi.fn(), loadCurrentUser: vi.fn(), replace: vi.fn(), errorMessage: vi.fn(),
}))
vi.mock('@/api/client', () => ({ authAPI: { getGuardianKakaoSignupStatus: status, completeGuardianKakaoSignup: complete } }))
vi.mock('@/stores/auth', () => ({ useAuthStore: () => ({ loadCurrentUser }) }))
vi.mock('vue-router', () => ({ useRouter: () => ({ replace }) }))
vi.mock('element-plus', () => ({ ElMessage: { success: vi.fn(), error: errorMessage } }))

function mountView() {
  return mount(GuardianSignupView, {
    global: {
      directives: { loading: {} },
      stubs: {
        ElCard: { template: '<section><slot name="header"/><slot/></section>' },
        ElAlert: { props: ['title'], template: '<p>{{ title }}<slot /></p>' },
        ElButton: { props: ['disabled'], template: '<button :disabled="disabled"><slot/></button>' },
        ElForm: { template: '<form><slot /></form>' },
        ElFormItem: { template: '<div><slot /></div>' },
        ElInput: {
          props: ['modelValue'], emits: ['update:modelValue', 'input'],
          template: '<input :value="modelValue" @input="$emit(\'update:modelValue\', $event.target.value); $emit(\'input\', $event.target.value)">',
        },
        ElCheckbox: {
          props: ['modelValue'], emits: ['update:modelValue'],
          template: '<label><input type="checkbox" :checked="modelValue" @change="$emit(\'update:modelValue\', $event.target.checked)"><slot/></label>',
        },
      },
    },
  })
}

const submitButton = (wrapper: ReturnType<typeof mountView>) =>
  wrapper.findAll('button').find(button => button.text() === '동의하고 연결 완료')!

describe('GuardianSignupView initial retention policy', () => {
  beforeEach(() => {
    status.mockReset().mockResolvedValue({ data: { ready: true, consentVersion: 'guardian-v1' } })
    complete.mockReset().mockResolvedValue({ data: {} })
    loadCurrentUser.mockReset().mockResolvedValue({})
    replace.mockReset().mockResolvedValue(undefined)
    errorMessage.mockReset()
  })

  it('shows the three-year orphan-account policy and requires explicit consent before submitting', async () => {
    const wrapper = mountView()
    await flushPromises()
    expect(wrapper.text()).toContain('마지막 학생 연결 해제일과 마지막 보호자 서비스 이용일 중 늦은 날부터 3년')
    expect(wrapper.text()).toContain('학생 연결 해제는 보호자 회원 탈퇴가 아닙니다.')
    expect(wrapper.text()).toContain('3년 보유 기간을 이유로 삭제 요청을 일괄 거절하지 않습니다.')
    expect(submitButton(wrapper).attributes('disabled')).toBeDefined()
    await wrapper.get('input:not([type="checkbox"])').setValue('5678')
    expect(submitButton(wrapper).attributes('disabled')).toBeDefined()
    await wrapper.get('input[type="checkbox"]').setValue(true)
    await submitButton(wrapper).trigger('click')
    await flushPromises()
    expect(complete).toHaveBeenCalledExactlyOnceWith({
      parentPhoneLast4: '5678', consentVersion: 'guardian-v1', privacyConsent: true,
    })
    expect(loadCurrentUser).toHaveBeenCalledOnce()
    expect(replace).toHaveBeenCalledWith('/guardian')
  })

  it('does not display or submit this policy under a different server consent version', async () => {
    status.mockResolvedValueOnce({ data: { ready: true, consentVersion: 'guardian-v2' } })
    const wrapper = mountView()
    await flushPromises()
    expect(wrapper.text()).toContain('동의서가 갱신되었습니다.')
    expect(wrapper.find('input[type="checkbox"]').exists()).toBe(false)
    expect(wrapper.text()).not.toContain('늦은 날부터 3년')
    expect(complete).not.toHaveBeenCalled()
  })

  it('does not collect consent if signup status cannot be loaded', async () => {
    status.mockRejectedValueOnce(new Error('expired'))
    const wrapper = mountView()
    await flushPromises()
    expect(wrapper.text()).toContain('보호자 가입 요청이 만료되었습니다.')
    expect(wrapper.find('input[type="checkbox"]').exists()).toBe(false)
    expect(complete).not.toHaveBeenCalled()
  })

  it('keeps the user on the consent screen if joining fails', async () => {
    complete.mockRejectedValueOnce({ response: { data: { message: '초대가 만료되었습니다.' } } })
    const wrapper = mountView()
    await flushPromises()
    await wrapper.get('input:not([type="checkbox"])').setValue('5678')
    await wrapper.get('input[type="checkbox"]').setValue(true)
    await submitButton(wrapper).trigger('click')
    await flushPromises()
    expect(errorMessage).toHaveBeenCalledWith('초대가 만료되었습니다.')
    expect(loadCurrentUser).not.toHaveBeenCalled()
    expect(replace).not.toHaveBeenCalled()
  })

  it('does not duplicate submission while joining is pending', async () => {
    let finish!: (value: unknown) => void
    complete.mockImplementationOnce(() => new Promise(resolve => { finish = resolve }))
    const wrapper = mountView()
    await flushPromises()
    await wrapper.get('input:not([type="checkbox"])').setValue('5678')
    await wrapper.get('input[type="checkbox"]').setValue(true)
    await submitButton(wrapper).trigger('click')
    await submitButton(wrapper).trigger('click')
    expect(complete).toHaveBeenCalledOnce()
    finish({ data: {} })
    await flushPromises()
  })
})
