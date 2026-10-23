import { flushPromises, mount } from '@vue/test-utils'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { operatorGuardianPrivacyAPI } from '@/api/client'
import OperatorGuardianPrivacyDialog from './OperatorGuardianPrivacyDialog.vue'

vi.mock('@/api/client', () => ({ operatorGuardianPrivacyAPI: { getExpired: vi.fn() } }))
const account = { accountId: 12, lifecycleId: 8, activeLinkCount: 0, lastUsedAt: '2023-10-01T00:00:00', lastUnlinkedAt: null, retentionStartedAt: '2023-10-01T00:00:00', purgeAfter: '2026-10-01T00:00:00' }
function mountDialog(visible = true) {
  return mount(OperatorGuardianPrivacyDialog, { props: { visible }, global: {
    directives: { loading: {} }, stubs: {
      ElDialog: { props: ['modelValue'], template: '<section v-if="modelValue"><slot/><slot name="footer"/></section>' },
      ElButton: { props: ['disabled'], template: '<button :disabled="disabled"><slot/></button>' },
      ElAlert: { template: '<p><slot/></p>' },
      GuardianPrivacyDialog: { name: 'GuardianPrivacyDialog', props: { visible: Boolean, operator: Boolean, account: Object }, emits: ['completed', 'update:visible'], template: '<button v-if="visible" data-test="complete-operator-purge" @click="$emit(\'completed\', {}); $emit(\'update:visible\', false)">파기 완료</button>' },
      KakaoUnlinkDialog: { name: 'KakaoUnlinkDialog', props: { visible: Boolean, operator: Boolean }, template: '<span v-if="visible">운영자 해제 대기</span>' },
    },
  } })
}
describe('OperatorGuardianPrivacyDialog', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    vi.mocked(operatorGuardianPrivacyAPI.getExpired).mockResolvedValue({ data: [account] } as never)
  })
  it('does not read global accounts until explicitly opened', async () => {
    const wrapper = mountDialog(false)
    await flushPromises()
    expect(operatorGuardianPrivacyAPI.getExpired).not.toHaveBeenCalled()
    await wrapper.setProps({ visible: true })
    await flushPromises()
    expect(operatorGuardianPrivacyAPI.getExpired).toHaveBeenCalledOnce()
    expect(wrapper.text()).toContain('현재 학원과 무관한 서비스 전체')
    expect(wrapper.text()).toContain('계정 #12 · 보호자 등록 #8')
  })
  it('passes the selected lifecycle to operator preview and reloads after completion', async () => {
    const wrapper = mountDialog()
    await flushPromises()
    await wrapper.get('[data-test="operator-review-12"]').trigger('click')
    const child = wrapper.findComponent({ name: 'GuardianPrivacyDialog' })
    expect(child.props('operator')).toBe(true)
    expect(child.props('account')).toEqual(account)
    vi.mocked(operatorGuardianPrivacyAPI.getExpired).mockResolvedValueOnce({ data: [] } as never)
    await wrapper.get('[data-test="complete-operator-purge"]').trigger('click')
    await flushPromises()
    expect(operatorGuardianPrivacyAPI.getExpired).toHaveBeenCalledTimes(2)
    expect(wrapper.text()).toContain('보유기간이 만료된 보호자가 없습니다.')
  })
  it('keeps the failed list open and allows a retry without exposing server details', async () => {
    vi.mocked(operatorGuardianPrivacyAPI.getExpired).mockRejectedValueOnce({ response: { data: { message: 'provider-secret' } } })
    const wrapper = mountDialog()
    await flushPromises()
    expect(wrapper.text()).toContain('운영자 권한을 확인해 주세요.')
    expect(wrapper.text()).not.toContain('provider-secret')
    await wrapper.get('[data-test="operator-refresh"]').trigger('click')
    await flushPromises()
    expect(wrapper.find('[data-test="operator-review-12"]').exists()).toBe(true)
  })
  it('opens the existing Kakao queue UI only with operator scope', async () => {
    const wrapper = mountDialog()
    await flushPromises()
    await wrapper.get('[data-test="operator-unlinks"]').trigger('click')
    const child = wrapper.findComponent({ name: 'KakaoUnlinkDialog' })
    expect(child.props()).toMatchObject({ operator: true, visible: true })
    expect(wrapper.get('[data-test="operator-refresh"]').attributes('disabled')).toBeDefined()
  })
})
