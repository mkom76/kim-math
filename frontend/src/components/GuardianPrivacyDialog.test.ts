import { flushPromises, mount } from '@vue/test-utils'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { ElMessage } from 'element-plus'
import { guardianAccountAPI, operatorGuardianPrivacyAPI, type GuardianAccountStatus, type GuardianPrivacyPreview } from '@/api/client'
import GuardianPrivacyDialog from './GuardianPrivacyDialog.vue'

vi.mock('@/api/client', () => ({ guardianAccountAPI: { preview: vi.fn(), withdraw: vi.fn() }, operatorGuardianPrivacyAPI: { preview: vi.fn(), purge: vi.fn() } }))
vi.mock('element-plus', () => ({ ElMessage: { success: vi.fn(), warning: vi.fn() } }))
const account: GuardianAccountStatus = { accountId: 12, lifecycleId: 8, activeLinkCount: 0, lastUsedAt: '2023-10-01T00:00:00', lastUnlinkedAt: null, retentionStartedAt: '2023-10-01T00:00:00', purgeAfter: '2026-10-01T00:00:00' }
const preview: GuardianPrivacyPreview = { ...account, reason: 'USER_REQUEST', impacts: [{ key: 'guardian', label: '보호자 동의', count: 1 }], blockers: [], eligible: true, accountWillBeDeleted: false, accountRetentionReason: '학생 역할이 사용하는 계정은 유지합니다.', kakaoUnlinkRequired: false }
const result = { accountId: 12, lifecycleId: 8, impacts: preview.impacts, accountDeleted: false, kakaoUnlinkRequests: 0 }
const dialog = { props: ['modelValue', 'showClose', 'closeOnClickModal', 'closeOnPressEscape'], template: '<section v-if="modelValue"><slot/><slot name="footer"/></section>' }
const button = { props: ['disabled', 'loading'], template: '<button :disabled="disabled || loading"><slot/></button>' }
const input = { props: ['modelValue', 'disabled'], emits: ['update:modelValue'], template: '<input :disabled="disabled" :value="modelValue" @input="$emit(\'update:modelValue\', $event.target.value)"/>' }
const checkbox = { props: ['modelValue', 'disabled'], emits: ['update:modelValue'], template: '<label><input type="checkbox" :disabled="disabled" :checked="modelValue" @change="$emit(\'update:modelValue\', $event.target.checked)"/><slot/></label>' }
function mountDialog(operator = false) {
  return mount(GuardianPrivacyDialog, { props: { visible: true, account, operator }, global: { stubs: { ElDialog: dialog, ElButton: button, ElInput: input, ElCheckbox: checkbox, ElAlert: { template: '<p><slot/></p>' } } } })
}
type Wrapper = ReturnType<typeof mountDialog>
async function review(wrapper: Wrapper) {
  await wrapper.get('[data-test="guardian-review"]').trigger('click')
  await flushPromises()
}
async function confirm(wrapper: Wrapper) {
  await wrapper.get('[data-test="guardian-account-confirmation"]').setValue('12')
  await wrapper.get('[data-test="guardian-lifecycle-confirmation"]').setValue('8')
  await wrapper.get('[data-test="guardian-irreversible-confirmation"] input').setValue(true)
}
function deferred<T>() {
  let resolve!: (value: T) => void
  const promise = new Promise<T>(callback => { resolve = callback })
  return { promise, resolve }
}

describe('GuardianPrivacyDialog', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    vi.mocked(guardianAccountAPI.preview).mockResolvedValue({ data: preview } as never)
    vi.mocked(guardianAccountAPI.withdraw).mockResolvedValue({ data: result } as never)
    vi.mocked(operatorGuardianPrivacyAPI.preview).mockResolvedValue({ data: { ...preview, reason: 'RETENTION_EXPIRED' } } as never)
    vi.mocked(operatorGuardianPrivacyAPI.purge).mockResolvedValue({ data: result } as never)
  })

  it('requires manual preview, exact account and lifecycle IDs, and irreversible confirmation', async () => {
    const wrapper = mountDialog()
    expect(guardianAccountAPI.preview).not.toHaveBeenCalled()
    expect(guardianAccountAPI.withdraw).not.toHaveBeenCalled()
    await review(wrapper)
    expect(guardianAccountAPI.preview).toHaveBeenCalledExactlyOnceWith({ reason: 'USER_REQUEST', identityVerified: false, confirmationAccountId: 12, confirmationLifecycleId: 8, confirmed: false })
    expect(wrapper.text()).toContain('보호자 동의: 1건')
    expect(wrapper.get('[data-test="guardian-execute"]').attributes('disabled')).toBeDefined()
    await confirm(wrapper)
    await wrapper.get('[data-test="guardian-account-confirmation"]').setValue('012')
    expect(wrapper.get('[data-test="guardian-execute"]').attributes('disabled')).toBeDefined()
    await wrapper.get('[data-test="guardian-account-confirmation"]').setValue('12')
    await wrapper.get('[data-test="guardian-lifecycle-confirmation"]').setValue('08')
    expect(wrapper.get('[data-test="guardian-execute"]').attributes('disabled')).toBeDefined()
    await wrapper.get('[data-test="guardian-lifecycle-confirmation"]').setValue('8')
    await wrapper.get('[data-test="guardian-execute"]').trigger('click')
    await flushPromises()
    expect(guardianAccountAPI.withdraw).toHaveBeenCalledExactlyOnceWith({ reason: 'USER_REQUEST', identityVerified: false, confirmationAccountId: 12, confirmationLifecycleId: 8, confirmed: true })
    expect(wrapper.emitted('completed')).toEqual([[result]])
    expect(wrapper.emitted('update:visible')).toEqual([[false]])
  })

  it('preserves shared roles and does not suggest Kakao unlinking for a shared account', async () => {
    const wrapper = mountDialog()
    await review(wrapper)
    expect(wrapper.text()).toContain('학생 역할이 사용하는 계정은 유지합니다.')
    expect(wrapper.find('[data-test="guardian-unlink-notice"]').exists()).toBe(false)
    await confirm(wrapper)
    await wrapper.get('[data-test="guardian-execute"]').trigger('click')
    await flushPromises()
    expect(ElMessage.success).toHaveBeenCalledWith(expect.stringContaining('다른 역할의 정보는 유지'))
    expect(ElMessage.warning).not.toHaveBeenCalled()
  })

  it('reports standalone Kakao unlinking as pending rather than completed', async () => {
    vi.mocked(guardianAccountAPI.preview).mockResolvedValueOnce({ data: { ...preview, accountWillBeDeleted: true, kakaoUnlinkRequired: true } } as never)
    vi.mocked(guardianAccountAPI.withdraw).mockResolvedValueOnce({ data: { ...result, accountDeleted: true, kakaoUnlinkRequests: 1 } } as never)
    const wrapper = mountDialog()
    await review(wrapper)
    expect(wrapper.get('[data-test="guardian-unlink-notice"]').text()).toContain('외부 요청이 성공하기 전까지')
    await confirm(wrapper)
    await wrapper.get('[data-test="guardian-execute"]').trigger('click')
    await flushPromises()
    expect(ElMessage.warning).toHaveBeenCalledWith(expect.stringContaining('1건은 대기 중'))
    expect(ElMessage.success).not.toHaveBeenCalled()
  })

  it('keeps the dialog open after failure and requires a fresh preview', async () => {
    vi.mocked(guardianAccountAPI.withdraw).mockRejectedValueOnce(new Error('network'))
    const wrapper = mountDialog()
    await review(wrapper)
    await confirm(wrapper)
    await wrapper.get('[data-test="guardian-execute"]').trigger('click')
    await flushPromises()
    expect(wrapper.get('[data-test="guardian-privacy-error"]').text()).toContain('삭제하지 못했습니다.')
    expect(wrapper.find('[data-test="guardian-execute"]').exists()).toBe(false)
    expect(wrapper.emitted('completed')).toBeUndefined()
    expect(wrapper.emitted('update:visible')).toBeUndefined()
    await review(wrapper)
    expect(wrapper.get('[data-test="guardian-account-confirmation"]').element).toHaveProperty('value', '')
  })

  it('shows blockers without an execution control', async () => {
    vi.mocked(guardianAccountAPI.preview).mockResolvedValueOnce({ data: { ...preview, eligible: false, blockers: ['확인되지 않은 데이터가 있습니다.'] } } as never)
    const wrapper = mountDialog()
    await review(wrapper)
    expect(wrapper.text()).toContain('확인되지 않은 데이터가 있습니다.')
    expect(wrapper.find('[data-test="guardian-execute"]').exists()).toBe(false)
  })

  it('discards stale preview when the same account has a new guardian registration', async () => {
    const pending = deferred<{ data: GuardianPrivacyPreview }>()
    vi.mocked(guardianAccountAPI.preview).mockReturnValueOnce(pending.promise as never)
    const wrapper = mountDialog()
    await wrapper.get('[data-test="guardian-review"]').trigger('click')
    await wrapper.setProps({ account: { ...account, lifecycleId: 9 } })
    pending.resolve({ data: preview })
    await flushPromises()
    expect(wrapper.find('[data-test="guardian-execute"]').exists()).toBe(false)
    expect(wrapper.text()).toContain('보호자 등록 #9')
  })

  it('rejects mismatched preview and result IDs', async () => {
    vi.mocked(guardianAccountAPI.preview).mockResolvedValueOnce({ data: { ...preview, lifecycleId: 9 } } as never)
    const wrapper = mountDialog()
    await review(wrapper)
    expect(wrapper.text()).toContain('확인한 계정과 응답이 다릅니다.')
    expect(wrapper.find('[data-test="guardian-execute"]').exists()).toBe(false)
    await review(wrapper)
    await confirm(wrapper)
    vi.mocked(guardianAccountAPI.withdraw).mockResolvedValueOnce({ data: { ...result, lifecycleId: 9 } } as never)
    await wrapper.get('[data-test="guardian-execute"]').trigger('click')
    await flushPromises()
    expect(wrapper.text()).toContain('재실행하지 말고')
    expect(wrapper.emitted('completed')).toBeUndefined()
  })

  it('blocks repeated execution and close controls while deletion is in flight', async () => {
    const pending = deferred<{ data: typeof result }>()
    vi.mocked(guardianAccountAPI.withdraw).mockReturnValueOnce(pending.promise as never)
    const wrapper = mountDialog()
    await review(wrapper)
    await confirm(wrapper)
    await wrapper.get('[data-test="guardian-execute"]').trigger('click')
    await wrapper.get('[data-test="guardian-execute"]').trigger('click')
    expect(guardianAccountAPI.withdraw).toHaveBeenCalledOnce()
    expect(wrapper.findComponent(dialog).props('showClose')).toBe(false)
    pending.resolve({ data: result })
    await flushPromises()
  })

  it('uses the global operator retention contract, not self withdrawal', async () => {
    const wrapper = mountDialog(true)
    await review(wrapper)
    await confirm(wrapper)
    await wrapper.get('[data-test="guardian-execute"]').trigger('click')
    await flushPromises()
    expect(operatorGuardianPrivacyAPI.purge).toHaveBeenCalledExactlyOnceWith(12, { reason: 'RETENTION_EXPIRED', identityVerified: false, confirmationAccountId: 12, confirmationLifecycleId: 8, confirmed: true })
    expect(guardianAccountAPI.withdraw).not.toHaveBeenCalled()
  })
})
