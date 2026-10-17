import { flushPromises, mount } from '@vue/test-utils'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import StudentConsentView from './StudentConsentView.vue'

const { status, agree, loadCurrentUser, logout, replace, errorMessage } = vi.hoisted(() => ({
  status: vi.fn(), agree: vi.fn(), loadCurrentUser: vi.fn(), logout: vi.fn(),
  replace: vi.fn(), errorMessage: vi.fn(),
}))
vi.mock('@/api/client', () => ({ authAPI: { getStudentConsentStatus: status, agreeStudentConsent: agree } }))
vi.mock('@/stores/auth', () => ({ useAuthStore: () => ({ loadCurrentUser, logout }) }))
vi.mock('vue-router', () => ({ useRouter: () => ({ replace }) }))
vi.mock('element-plus', () => ({ ElMessage: { success: vi.fn(), error: errorMessage } }))

function mountView() {
  return mount(StudentConsentView, {
    global: {
      directives: { loading: {} },
      stubs: {
        ElCard: { template: '<section><slot name="header"/><slot/></section>' },
        ElAlert: { props: ['title'], template: '<p>{{ title }}</p>' },
        ElButton: { props: ['disabled'], template: '<button :disabled="disabled"><slot/></button>' },
        ElCheckbox: {
          props: ['modelValue', 'disabled'], emits: ['update:modelValue'],
          template: '<label><input type="checkbox" :disabled="disabled" :checked="modelValue" @change="$emit(\'update:modelValue\', $event.target.checked)"><slot/></label>',
        },
      },
    },
  })
}

describe('StudentConsentView', () => {
  beforeEach(() => {
    status.mockReset().mockResolvedValue({ data: { required: true, consentVersion: 'student-v2', minimumAge: 15 } })
    agree.mockReset().mockResolvedValue({ data: { required: false, consentVersion: 'student-v2', minimumAge: 15 } })
    loadCurrentUser.mockReset().mockResolvedValue({})
    logout.mockReset().mockResolvedValue(undefined)
    replace.mockReset().mockResolvedValue(undefined)
    errorMessage.mockReset()
  })

  it('requires both unchecked age and privacy confirmations and submits the server version', async () => {
    const wrapper = mountView()
    await flushPromises()
    expect(wrapper.text()).toContain('최종 퇴원 후 3년')
    expect(wrapper.text()).toContain('학생 ID, PIN 인증 정보')
    expect(wrapper.text()).toContain('기존 동의 기록은 유지됩니다')
    expect(wrapper.text()).toContain('만 15세 이상')
    const checkboxes = wrapper.findAll('input[type="checkbox"]')
    expect(checkboxes).toHaveLength(2)
    expect(wrapper.get('.agree-button').attributes('disabled')).toBeDefined()
    await checkboxes[0]!.setValue(true)
    expect(wrapper.get('.agree-button').attributes('disabled')).toBeDefined()
    await checkboxes[1]!.setValue(true)
    await wrapper.get('.agree-button').trigger('click')
    await flushPromises()

    expect(agree).toHaveBeenCalledExactlyOnceWith({
      consentVersion: 'student-v2', minimumAgeConfirmed: true, privacyConsent: true,
    })
    expect(loadCurrentUser).toHaveBeenCalledOnce()
    expect(replace).toHaveBeenCalledWith('/student/dashboard')
  })

  it('never substitutes a local document for an unsupported server version', async () => {
    status.mockResolvedValue({ data: { required: true, consentVersion: 'student-v3', minimumAge: 15 } })
    const wrapper = mountView()
    await flushPromises()
    expect(wrapper.text()).toContain('동의서가 갱신되었습니다')
    expect(wrapper.find('input[type="checkbox"]').exists()).toBe(false)
    expect(wrapper.find('.agree-button').exists()).toBe(false)
    expect(agree).not.toHaveBeenCalled()
  })

  it('rehydrates and leaves the gate when a different tab already completed consent', async () => {
    status.mockResolvedValue({ data: { required: false, consentVersion: 'student-v2', minimumAge: 15 } })
    const wrapper = mountView()
    await flushPromises()
    expect(loadCurrentUser).toHaveBeenCalledOnce()
    expect(replace).toHaveBeenCalledWith('/student/dashboard')
    expect(agree).not.toHaveBeenCalled()
    wrapper.unmount()
  })

  it('declines by logout only, without consent or automatic data deletion', async () => {
    const wrapper = mountView()
    await flushPromises()
    expect(wrapper.text()).toContain('기존 기록을 삭제하거나 동의를 철회하는 처리는 아닙니다')
    await wrapper.get('.decline-button').trigger('click')
    await flushPromises()
    expect(logout).toHaveBeenCalledOnce()
    expect(replace).toHaveBeenCalledWith('/login')
    expect(agree).not.toHaveBeenCalled()
  })

  it('keeps the user on the gate after an agreement failure', async () => {
    agree.mockRejectedValue({ response: { data: { message: '동의서 버전이 변경되었습니다.' } } })
    const wrapper = mountView()
    await flushPromises()
    for (const checkbox of wrapper.findAll('input[type="checkbox"]')) await checkbox.setValue(true)
    await wrapper.get('.agree-button').trigger('click')
    await flushPromises()
    expect(errorMessage).toHaveBeenCalledWith('동의서 버전이 변경되었습니다.')
    expect(loadCurrentUser).not.toHaveBeenCalled()
    expect(replace).not.toHaveBeenCalled()
  })

  it('allows logout even when loading the policy fails', async () => {
    status.mockRejectedValue(new Error('network'))
    const wrapper = mountView()
    await flushPromises()
    expect(wrapper.find('.agree-button').exists()).toBe(false)
    await wrapper.get('.decline-button').trigger('click')
    await flushPromises()
    expect(logout).toHaveBeenCalledOnce()
    expect(replace).toHaveBeenCalledWith('/login')
  })

  it('does not allow duplicate submission or logout while submission is pending', async () => {
    let finish: ((value: unknown) => void) | undefined
    agree.mockImplementation(() => new Promise(resolve => { finish = resolve }))
    const wrapper = mountView()
    await flushPromises()
    for (const checkbox of wrapper.findAll('input[type="checkbox"]')) await checkbox.setValue(true)
    await wrapper.get('.agree-button').trigger('click')
    await wrapper.get('.agree-button').trigger('click')
    await wrapper.get('.decline-button').trigger('click')
    expect(agree).toHaveBeenCalledOnce()
    expect(logout).not.toHaveBeenCalled()
    finish!({ data: { required: false } })
    await flushPromises()
  })
})
