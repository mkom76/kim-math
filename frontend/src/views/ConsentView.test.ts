import { flushPromises, mount } from '@vue/test-utils'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import ConsentView from './ConsentView.vue'

const { getConsent, agree } = vi.hoisted(() => ({ getConsent: vi.fn(), agree: vi.fn() }))
vi.mock('@/api/client', () => ({ consentAPI: { get: getConsent, agree } }))
vi.mock('vue-router', () => ({ useRoute: () => ({ params: { token: 'consent-token' } }) }))
vi.mock('element-plus', () => ({ ElMessage: { success: vi.fn(), error: vi.fn() } }))

function mountView() {
  return mount(ConsentView, {
    global: {
      directives: { loading: {} },
      stubs: {
        ElAlert: { props: ['title'], template: '<p>{{ title }}</p>' },
        ElButton: { template: '<button><slot /></button>' },
        ElCheckbox: {
          props: ['modelValue'], emits: ['update:modelValue'],
          template: '<label><input type="checkbox" :checked="modelValue" @change="$emit(\'update:modelValue\', $event.target.checked)"><slot /></label>',
        },
        ElInput: {
          props: ['modelValue'], emits: ['update:modelValue', 'input'],
          template: '<input :value="modelValue" @input="$emit(\'update:modelValue\', $event.target.value)">',
        },
      },
    },
  })
}

function consent(version: string) {
  return { data: { consentVersion: version, studentName: '학생', parentName: '보호자',
    parentPhoneMasked: '010-****-1234', academyName: '학원', className: '반',
    alreadyConsented: false, expired: false } }
}

describe('ConsentView document versions', () => {
  beforeEach(() => {
    getConsent.mockReset()
    agree.mockReset().mockResolvedValue(undefined)
  })

  it('shows the original text for an existing v1 link', async () => {
    getConsent.mockResolvedValue(consent('v1'))
    const wrapper = mountView()
    await flushPromises()

    expect(wrapper.text()).toContain('졸업·퇴원 후 3년 (회계·민원 대응)')
    expect(wrapper.text()).not.toContain('최종 퇴원')
    expect(getConsent).toHaveBeenCalledWith('consent-token')
  })

  it('shows and submits the new three-year policy for a v2 link', async () => {
    getConsent.mockResolvedValue(consent('v2'))
    const wrapper = mountView()
    await flushPromises()

    expect(wrapper.text()).toContain('재원 기간 및 최종 퇴원 후 3년')
    expect(wrapper.text()).not.toMatch(/회계|결제/)
    await wrapper.get('input[type="checkbox"]').setValue(true)
    await wrapper.get('#phone4').setValue('1234')
    await wrapper.get('button').trigger('click')
    await flushPromises()

    expect(agree).toHaveBeenCalledWith('consent-token', '1234')
    expect(wrapper.text()).toContain('개인정보 수집·이용에 동의해 주셔서 감사합니다.')
  })

  it('does not show a different document or accept an unknown version', async () => {
    getConsent.mockResolvedValue(consent('future-version'))
    const wrapper = mountView()
    await flushPromises()

    expect(wrapper.text()).toContain('지원하지 않는 동의서 버전')
    expect(wrapper.find('input[type="checkbox"]').exists()).toBe(false)
    expect(wrapper.find('button').exists()).toBe(false)
    expect(agree).not.toHaveBeenCalled()
  })
})
