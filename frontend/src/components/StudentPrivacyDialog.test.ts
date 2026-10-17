import { flushPromises, mount } from '@vue/test-utils'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { ElMessage } from 'element-plus'
import { studentPrivacyAPI, type Student, type StudentPrivacyPreview } from '@/api/client'
import StudentPrivacyDialog from './StudentPrivacyDialog.vue'

vi.mock('@/api/client', () => ({
  studentPrivacyAPI: { getExpired: vi.fn(), preview: vi.fn(), purge: vi.fn(), withdraw: vi.fn(), restore: vi.fn() },
}))
vi.mock('element-plus', () => ({ ElMessage: { success: vi.fn(), error: vi.fn(), warning: vi.fn() } }))

const student: Student = {
  id: 3, name: '김학생', grade: '고1', school: '고등학교', academyId: 1,
  enrollments: [{ classId: 11, className: '종강반', status: 'COMPLETED', canManage: true }],
}
const withdrawnStudent: Student = { ...student, withdrawnAt: '2023-10-01T10:00:00', purgeAfter: '2026-10-01T10:00:00' }
const preview: StudentPrivacyPreview = {
  studentId: 3, studentName: '김학생', reason: 'USER_REQUEST', impacts: [
    { key: 'student', label: '학생 정보', count: 1 },
    { key: 'homework', label: '과제 기록', count: 4 },
  ], blockers: [], eligible: true, accountWillBeDeleted: false,
  accountRetentionReason: '보호자 역할이 사용하는 계정은 유지합니다.',
  kakaoUnlinkRequired: false,
}
const slotStub = { template: '<div><slot /></div>' }
const dialogStub = {
  name: 'ElDialog',
  props: ['modelValue', 'title', 'showClose', 'closeOnClickModal', 'closeOnPressEscape'],
  template: '<section v-if="modelValue"><h1>{{ title }}</h1><slot /><slot name="footer" /></section>',
}
const buttonStub = {
  props: ['disabled', 'loading'],
  template: '<button :disabled="disabled || loading"><slot /></button>',
}
const inputStub = {
  props: ['modelValue', 'disabled'], emits: ['update:modelValue'],
  template: '<input :value="modelValue" :disabled="disabled" @input="$emit(\'update:modelValue\', $event.target.value)" />',
}
const selectStub = {
  props: ['modelValue', 'disabled'], emits: ['update:modelValue'],
  template: '<select :value="modelValue" :disabled="disabled" @change="$emit(\'update:modelValue\', $event.target.value)"><option value=""></option><slot /></select>',
}
const checkboxStub = {
  props: ['modelValue', 'disabled'], emits: ['update:modelValue'],
  template: '<label><input type="checkbox" :checked="modelValue" :disabled="disabled" @change="$emit(\'update:modelValue\', $event.target.checked)" /><slot /></label>',
}

async function mountDialog(selectedStudent: Student | null = student) {
  const wrapper = mount(StudentPrivacyDialog, {
    props: { visible: true, student: selectedStudent },
    global: {
      directives: { loading: () => {} },
      stubs: {
        ElDialog: dialogStub, ElButton: buttonStub, ElInput: inputStub, ElSelect: selectStub,
        ElCheckbox: checkboxStub, ElAlert: slotStub, ElEmpty: true,
        ElOption: { props: ['value', 'label'], template: '<option :value="value">{{ label }}</option>' },
      },
    },
  })
  await flushPromises()
  return wrapper
}

type Wrapper = Awaited<ReturnType<typeof mountDialog>>

async function reviewPurge(wrapper: Wrapper) {
  await wrapper.get('[data-test="privacy-reason"]').setValue('USER_REQUEST')
  await wrapper.get('[data-test="preview-privacy"]').trigger('click')
  await flushPromises()
}

async function confirmPurge(wrapper: Wrapper) {
  await wrapper.get('[data-test="identity-verified"] input').setValue(true)
  await wrapper.get('[data-test="purge-confirmation"]').setValue('3')
}

function deferred<T>() {
  let resolve!: (value: T) => void
  let reject!: (value: unknown) => void
  const promise = new Promise<T>((resolvePromise, rejectPromise) => { resolve = resolvePromise; reject = rejectPromise })
  return { promise, resolve, reject }
}

describe('StudentPrivacyDialog', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    vi.mocked(studentPrivacyAPI.getExpired).mockResolvedValue({ data: [withdrawnStudent] } as never)
    vi.mocked(studentPrivacyAPI.preview).mockResolvedValue({ data: preview } as never)
    vi.mocked(studentPrivacyAPI.purge).mockResolvedValue({ data: { studentId: 3, impacts: preview.impacts, accountDeleted: false, kakaoUnlinkRequests: 0 } } as never)
    vi.mocked(studentPrivacyAPI.withdraw).mockResolvedValue({ data: withdrawnStudent } as never)
    vi.mocked(studentPrivacyAPI.restore).mockResolvedValue({ data: student } as never)
  })

  it('requires a reason for preview and identity verification plus exact student ID for irreversible execution', async () => {
    const wrapper = await mountDialog()
    expect(wrapper.get('[data-test="preview-privacy"]').attributes('disabled')).toBeDefined()
    await reviewPurge(wrapper)
    expect(studentPrivacyAPI.preview).toHaveBeenCalledExactlyOnceWith(3, { reason: 'USER_REQUEST' })
    expect(wrapper.text()).toContain('과제 기록: 4건')
    expect(wrapper.text()).toContain('복구할 수 없습니다')
    expect(wrapper.text()).toContain('보호자 역할이 사용하는 계정은 유지합니다.')
    expect(wrapper.get('[data-test="purge-privacy"]').attributes('disabled')).toBeDefined()
    await wrapper.get('[data-test="purge-confirmation"]').setValue('3')
    expect(wrapper.get('[data-test="purge-privacy"]').attributes('disabled')).toBeDefined()
    await wrapper.get('[data-test="identity-verified"] input').setValue(true)
    await wrapper.get('[data-test="purge-confirmation"]').setValue('03')
    expect(wrapper.get('[data-test="purge-privacy"]').attributes('disabled')).toBeDefined()
    await wrapper.get('[data-test="purge-confirmation"]').setValue('3')
    await wrapper.get('[data-test="purge-privacy"]').trigger('click')
    await flushPromises()
    expect(studentPrivacyAPI.purge).toHaveBeenCalledExactlyOnceWith(3, {
      reason: 'USER_REQUEST', identityVerified: true, confirmationStudentId: 3,
    })
    expect(wrapper.emitted('updated')).toHaveLength(1)
    expect(wrapper.emitted('update:visible')).toEqual([[false]])
  })

  it('clears the preview and typed confirmation when the reason changes', async () => {
    const wrapper = await mountDialog()
    await reviewPurge(wrapper)
    await confirmPurge(wrapper)
    await wrapper.get('[data-test="privacy-reason"]').setValue('RETENTION_EXPIRED')
    expect(wrapper.find('[data-test="purge-privacy"]').exists()).toBe(false)
    expect(wrapper.find('[data-test="purge-confirmation"]').exists()).toBe(false)
    expect(studentPrivacyAPI.purge).not.toHaveBeenCalled()
  })

  it('explains that deleting a standalone Kakao account queues external unlinking rather than completing it', async () => {
    vi.mocked(studentPrivacyAPI.preview).mockResolvedValue({ data: {
      ...preview, accountWillBeDeleted: true, accountRetentionReason: null, kakaoUnlinkRequired: true,
    } } as never)
    vi.mocked(studentPrivacyAPI.purge).mockResolvedValue({ data: {
      studentId: 3, impacts: preview.impacts, accountDeleted: true, kakaoUnlinkRequests: 1,
    } } as never)
    const wrapper = await mountDialog()
    await reviewPurge(wrapper)
    expect(wrapper.get('[data-test="kakao-unlink-notice"]').text()).toContain('외부 요청이 성공하기 전까지 완료되지 않습니다')
    await confirmPurge(wrapper)
    await wrapper.get('[data-test="purge-privacy"]').trigger('click')
    await flushPromises()
    expect(ElMessage.warning).toHaveBeenCalledWith(expect.stringContaining('카카오 연결 해제 1건은 대기 중'))
    expect(ElMessage.success).not.toHaveBeenCalled()
    expect(wrapper.emitted('updated')).toHaveLength(1)
  })

  it('does not suggest unlinking a shared guardian account and reports zero-job purge normally', async () => {
    const wrapper = await mountDialog()
    await reviewPurge(wrapper)
    expect(wrapper.find('[data-test="kakao-unlink-notice"]').exists()).toBe(false)
    expect(wrapper.text()).toContain('보호자 역할이 사용하는 계정은 유지합니다.')
    await confirmPurge(wrapper)
    await wrapper.get('[data-test="purge-privacy"]').trigger('click')
    await flushPromises()
    expect(ElMessage.success).toHaveBeenCalledWith('학생 개인정보를 파기했습니다.')
    expect(ElMessage.warning).not.toHaveBeenCalled()
  })

  it('shows server blockers and does not offer execution', async () => {
    vi.mocked(studentPrivacyAPI.preview).mockResolvedValue({ data: {
      ...preview, eligible: false, blockers: ['보유기간이 아직 만료되지 않았습니다.'],
    } } as never)
    const wrapper = await mountDialog()
    await reviewPurge(wrapper)
    expect(wrapper.text()).toContain('보유기간이 아직 만료되지 않았습니다.')
    expect(wrapper.find('[data-test="purge-privacy"]').exists()).toBe(false)
  })

  it('ignores a stale preview when another student is selected', async () => {
    const pending = deferred<{ data: StudentPrivacyPreview }>()
    vi.mocked(studentPrivacyAPI.preview).mockReturnValue(pending.promise as never)
    const wrapper = await mountDialog()
    await wrapper.get('[data-test="privacy-reason"]').setValue('USER_REQUEST')
    await wrapper.get('[data-test="preview-privacy"]').trigger('click')
    await wrapper.setProps({ student: { ...student, id: 4, name: '다른학생' } })
    pending.resolve({ data: preview })
    await flushPromises()
    expect(wrapper.text()).toContain('다른학생 #4')
    expect(wrapper.find('[data-test="purge-privacy"]').exists()).toBe(false)
    expect(wrapper.text()).not.toContain('과제 기록: 4건')
  })

  it('does not accept a mismatched preview target', async () => {
    vi.mocked(studentPrivacyAPI.preview).mockResolvedValue({ data: { ...preview, studentId: 4 } } as never)
    const wrapper = await mountDialog()
    await reviewPurge(wrapper)
    expect(wrapper.text()).toContain('확인한 학생과 파기 대상이 다릅니다.')
    expect(wrapper.find('[data-test="purge-privacy"]').exists()).toBe(false)
  })

  it('displays preview errors without offering execution', async () => {
    vi.mocked(studentPrivacyAPI.preview).mockRejectedValue({ response: { data: { message: '파기 대상 조회 실패' } } })
    const wrapper = await mountDialog()
    await reviewPurge(wrapper)
    expect(wrapper.get('[data-test="privacy-error"]').text()).toContain('파기 대상 조회 실패')
    expect(wrapper.find('[data-test="purge-privacy"]').exists()).toBe(false)
    expect(wrapper.get('[data-test="close-privacy"]').attributes('disabled')).toBeUndefined()
  })

  it('prevents closing and duplicate purge submissions while processing', async () => {
    const pending = deferred<unknown>()
    vi.mocked(studentPrivacyAPI.purge).mockReturnValue(pending.promise as never)
    const wrapper = await mountDialog()
    await reviewPurge(wrapper)
    await confirmPurge(wrapper)
    await wrapper.get('[data-test="purge-privacy"]').trigger('click')
    await wrapper.get('[data-test="purge-privacy"]').trigger('click')
    wrapper.findComponent({ name: 'ElDialog' }).vm.$emit('update:modelValue', false)
    expect(wrapper.get('[data-test="close-privacy"]').attributes('disabled')).toBeDefined()
    expect(wrapper.findComponent({ name: 'ElDialog' }).props()).toMatchObject({ showClose: false, closeOnClickModal: false, closeOnPressEscape: false })
    expect(studentPrivacyAPI.purge).toHaveBeenCalledOnce()
    expect(wrapper.emitted('update:visible')).toBeUndefined()
    pending.resolve({ data: { studentId: 3 } })
    await flushPromises()
    expect(wrapper.emitted('update:visible')).toEqual([[false]])
  })

  it('surfaces purge errors and requires a fresh preview after failure', async () => {
    vi.mocked(studentPrivacyAPI.purge).mockRejectedValue({ response: { data: { message: '계정 상태가 변경되었습니다.' } } })
    const wrapper = await mountDialog()
    await reviewPurge(wrapper)
    await confirmPurge(wrapper)
    await wrapper.get('[data-test="purge-privacy"]').trigger('click')
    await flushPromises()
    expect(wrapper.get('[data-test="privacy-error"]').text()).toContain('계정 상태가 변경되었습니다.')
    expect(ElMessage.error).toHaveBeenCalledWith('계정 상태가 변경되었습니다.')
    expect(wrapper.find('[data-test="purge-privacy"]').exists()).toBe(false)
    expect(wrapper.emitted('updated')).toBeUndefined()
  })

  it('blocks final withdrawal while a class is active or scheduled', async () => {
    for (const status of ['ACTIVE', 'SCHEDULED'] as const) {
      const wrapper = await mountDialog({ ...student, enrollments: [{ ...student.enrollments![0]!, status }] })
      expect(wrapper.get('[data-test="request-withdraw"]').attributes('disabled')).toBeDefined()
      expect(wrapper.text()).toContain('개별 반 종강·이동은 퇴원이 아닙니다.')
    }
    expect(studentPrivacyAPI.withdraw).not.toHaveBeenCalled()
  })

  it('records final withdrawal only after exact ID confirmation and clears prior purge review', async () => {
    const wrapper = await mountDialog()
    await reviewPurge(wrapper)
    await wrapper.get('[data-test="request-withdraw"]').trigger('click')
    expect(wrapper.get('[data-test="change-lifecycle"]').attributes('disabled')).toBeDefined()
    await wrapper.get('[data-test="lifecycle-confirmation"]').setValue('3')
    await wrapper.get('[data-test="change-lifecycle"]').trigger('click')
    await flushPromises()
    expect(studentPrivacyAPI.withdraw).toHaveBeenCalledExactlyOnceWith(3, 3)
    expect(wrapper.text()).toContain('최종 퇴원일')
    expect(wrapper.find('[data-test="purge-privacy"]').exists()).toBe(false)
    expect(wrapper.emitted('updated')).toHaveLength(1)
  })

  it('restores enrollment status separately from class assignment and reports server failures', async () => {
    vi.mocked(studentPrivacyAPI.restore).mockRejectedValue({ response: { data: { message: '복귀할 수 없습니다.' } } })
    const wrapper = await mountDialog(withdrawnStudent)
    await wrapper.get('[data-test="request-restore"]').trigger('click')
    expect(wrapper.text()).toContain('반 배정은 별도로 진행합니다.')
    await wrapper.get('[data-test="lifecycle-confirmation"]').setValue('3')
    await wrapper.get('[data-test="change-lifecycle"]').trigger('click')
    await flushPromises()
    expect(studentPrivacyAPI.restore).toHaveBeenCalledExactlyOnceWith(3, 3)
    expect(wrapper.text()).toContain('복귀할 수 없습니다.')
    expect(wrapper.emitted('updated')).toBeUndefined()
  })

  it('clears withdrawal dates after restoration without assigning any classes', async () => {
    const wrapper = await mountDialog(withdrawnStudent)
    await wrapper.get('[data-test="request-restore"]').trigger('click')
    await wrapper.get('[data-test="lifecycle-confirmation"]').setValue('3')
    await wrapper.get('[data-test="change-lifecycle"]').trigger('click')
    await flushPromises()
    expect(studentPrivacyAPI.restore).toHaveBeenCalledExactlyOnceWith(3, 3)
    expect(wrapper.find('[data-test="request-withdraw"]').exists()).toBe(true)
    expect(wrapper.text()).not.toContain('파기 기준일')
    expect(ElMessage.success).toHaveBeenCalledWith('재원 상태로 복귀했습니다. 반 배정은 별도로 진행해주세요.')
    expect(wrapper.emitted('updated')).toHaveLength(1)
  })

  it('lists expired students and reviews them individually without automatic deletion', async () => {
    vi.mocked(studentPrivacyAPI.preview).mockResolvedValue({ data: { ...preview, reason: 'RETENTION_EXPIRED' } } as never)
    const wrapper = await mountDialog(null)
    expect(studentPrivacyAPI.getExpired).toHaveBeenCalledOnce()
    expect(wrapper.text()).toContain('김학생 #3')
    expect(wrapper.text()).toContain('자동으로 삭제하지 않습니다.')
    expect(studentPrivacyAPI.purge).not.toHaveBeenCalled()
    await wrapper.get('[data-test="review-expired"]').trigger('click')
    await wrapper.get('[data-test="preview-privacy"]').trigger('click')
    await flushPromises()
    expect(studentPrivacyAPI.preview).toHaveBeenCalledExactlyOnceWith(3, { reason: 'RETENTION_EXPIRED' })
    await confirmPurge(wrapper)
    await wrapper.get('[data-test="purge-privacy"]').trigger('click')
    await flushPromises()
    expect(wrapper.find('[data-test="review-expired"]').exists()).toBe(false)
    expect(wrapper.emitted('updated')).toHaveLength(1)
    expect(wrapper.emitted('update:visible')).toBeUndefined()
  })

  it('discards a stale expired lookup response and displays a current lookup failure', async () => {
    const pending = deferred<{ data: Student[] }>()
    vi.mocked(studentPrivacyAPI.getExpired).mockReturnValueOnce(pending.promise as never)
    const wrapper = await mountDialog(null)
    await wrapper.setProps({ student })
    pending.resolve({ data: [withdrawnStudent] })
    await flushPromises()
    expect(wrapper.find('[data-test="review-expired"]').exists()).toBe(false)
    vi.mocked(studentPrivacyAPI.getExpired).mockRejectedValueOnce({ response: { data: { message: '만료 대상 조회 실패' } } })
    await wrapper.setProps({ student: null })
    await flushPromises()
    expect(wrapper.text()).toContain('만료 대상 조회 실패')
  })
})
