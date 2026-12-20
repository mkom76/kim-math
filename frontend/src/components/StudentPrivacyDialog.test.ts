import { flushPromises, mount } from '@vue/test-utils'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { ElMessage } from 'element-plus'
import { studentPrivacyAPI, type Student, type StudentPrivacyPreview, type StudentPrivacyPurgeResult } from '@/api/client'
import StudentPrivacyDialog from './StudentPrivacyDialog.vue'

vi.mock('@/api/client', () => ({
  studentPrivacyAPI: {
    getExpired: vi.fn(), preview: vi.fn(), purge: vi.fn(), withdraw: vi.fn(), restore: vi.fn(),
    getPrintNotebookFiles: vi.fn(), retryPrintNotebookFile: vi.fn(),
  },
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
  printNotebooks: { revision: 'empty-revision', jobs: 0, studentCopies: 0, files: 0, sharedJobs: 0, otherStudentCopies: 0 },
}
const purgeResult: StudentPrivacyPurgeResult = {
  studentId: 3, impacts: preview.impacts, accountDeleted: false, kakaoUnlinkRequests: 0,
  printNotebooks: preview.printNotebooks, printNotebookDeletionBatchId: null,
  printNotebookCleanup: { status: 'COMPLETED', pendingFiles: 0 },
}
const notebookPreview: StudentPrivacyPreview = {
  ...preview,
  printNotebooks: { revision: 'shared-revision', jobs: 2, studentCopies: 3, files: 1, sharedJobs: 1, otherStudentCopies: 2 },
}
const fileDeletion = { id: 12, createdAt: '2026-08-02T10:00:00', attempts: 2, lastFailure: 'FILE_DELETE_FAILED' }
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
    vi.mocked(studentPrivacyAPI.purge).mockResolvedValue({ data: purgeResult } as never)
    vi.mocked(studentPrivacyAPI.withdraw).mockResolvedValue({ data: withdrawnStudent } as never)
    vi.mocked(studentPrivacyAPI.restore).mockResolvedValue({ data: student } as never)
    vi.mocked(studentPrivacyAPI.getPrintNotebookFiles).mockResolvedValue({ data: [] } as never)
    vi.mocked(studentPrivacyAPI.retryPrintNotebookFile).mockResolvedValue({ data: { status: 'COMPLETED', pendingFiles: 0 } } as never)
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
      printNotebookRevision: 'empty-revision', printNotebookAcknowledged: false,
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
      ...purgeResult, accountDeleted: true, kakaoUnlinkRequests: 1,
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
    pending.resolve({ data: purgeResult })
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

  it('requires separate acknowledgement of whole jobs and shared ZIPs and sends the reviewed revision', async () => {
    vi.mocked(studentPrivacyAPI.preview).mockResolvedValue({ data: notebookPreview } as never)
    const wrapper = await mountDialog()
    await reviewPurge(wrapper)
    expect(wrapper.get('[data-test="print-notebook-impact"]').text()).toContain('관련 제작 작업: 2건')
    expect(wrapper.get('[data-test="print-notebook-impact"]').text()).toContain('다른 학생 제작 복사본: 2건')
    expect(wrapper.get('[data-test="print-notebook-shared-warning"]').text()).toContain('제작 작업과 ZIP 전체를 파기')
    expect(wrapper.text()).toContain('다른 학생의 원래 성적·학습 기록')
    expect(wrapper.text()).toContain('같은 학생이 여러 번 포함될 수 있습니다')
    await confirmPurge(wrapper)
    expect(wrapper.get('[data-test="purge-privacy"]').attributes('disabled')).toBeDefined()
    await wrapper.get('[data-test="print-notebook-acknowledged"] input').setValue(true)
    await wrapper.get('[data-test="purge-privacy"]').trigger('click')
    await flushPromises()
    expect(studentPrivacyAPI.purge).toHaveBeenCalledExactlyOnceWith(3, {
      reason: 'USER_REQUEST', identityVerified: true, confirmationStudentId: 3,
      printNotebookRevision: 'shared-revision', printNotebookAcknowledged: true,
    })
  })

  it('clears HWPX acknowledgement on a fresh preview, reason change and student change', async () => {
    vi.mocked(studentPrivacyAPI.preview).mockResolvedValue({ data: notebookPreview } as never)
    const wrapper = await mountDialog()
    await reviewPurge(wrapper)
    await wrapper.get('[data-test="print-notebook-acknowledged"] input').setValue(true)
    await wrapper.get('[data-test="preview-privacy"]').trigger('click')
    await flushPromises()
    expect(wrapper.get<HTMLInputElement>('[data-test="print-notebook-acknowledged"] input').element.checked).toBe(false)
    await wrapper.get('[data-test="print-notebook-acknowledged"] input').setValue(true)
    await wrapper.get('[data-test="privacy-reason"]').setValue('RETENTION_EXPIRED')
    vi.mocked(studentPrivacyAPI.preview).mockResolvedValue({ data: { ...notebookPreview, reason: 'RETENTION_EXPIRED' } } as never)
    await wrapper.get('[data-test="preview-privacy"]').trigger('click')
    await flushPromises()
    expect(wrapper.get<HTMLInputElement>('[data-test="print-notebook-acknowledged"] input').element.checked).toBe(false)
    await wrapper.get('[data-test="print-notebook-acknowledged"] input').setValue(true)
    await wrapper.setProps({ student: { ...student, id: 4, name: '다른학생' } })
    await flushPromises()
    vi.mocked(studentPrivacyAPI.preview).mockResolvedValue({ data: { ...notebookPreview, studentId: 4 } } as never)
    await reviewPurge(wrapper)
    expect(wrapper.get<HTMLInputElement>('[data-test="print-notebook-acknowledged"] input').element.checked).toBe(false)
  })

  it.each([undefined, { ...preview.printNotebooks, revision: '' }, { ...preview.printNotebooks, jobs: -1 }])(
    'blocks execution when the HWPX preview boundary is absent or invalid: %j', async printNotebooks => {
      vi.mocked(studentPrivacyAPI.preview).mockResolvedValue({ data: { ...preview, printNotebooks } } as never)
      const wrapper = await mountDialog()
      await reviewPurge(wrapper)
      await confirmPurge(wrapper)
      expect(wrapper.get('[data-test="print-notebook-impact-error"]').text()).toContain('파기를 진행할 수 없습니다')
      expect(wrapper.get('[data-test="purge-privacy"]').attributes('disabled')).toBeDefined()
      expect(studentPrivacyAPI.purge).not.toHaveBeenCalled()
    },
  )

  it('keeps file pending and Kakao pending visible together without announcing completion', async () => {
    vi.mocked(studentPrivacyAPI.purge).mockResolvedValue({ data: {
      ...purgeResult, kakaoUnlinkRequests: 1, printNotebookDeletionBatchId: 'batch-1',
      printNotebookCleanup: { status: 'PENDING', pendingFiles: 2 },
    } } as never)
    const wrapper = await mountDialog()
    await reviewPurge(wrapper)
    await confirmPurge(wrapper)
    await wrapper.get('[data-test="purge-privacy"]').trigger('click')
    await flushPromises()
    expect(wrapper.get('[data-test="purge-result-notice"]').text()).toContain('제작 복사본은 파기했습니다')
    expect(wrapper.get('[data-test="purge-result-notice"]').text()).toContain('서버 ZIP 2건은 정리 대기 중')
    expect(wrapper.get('[data-test="purge-result-notice"]').text()).toContain('카카오 연결 해제 1건은 대기 중')
    expect(wrapper.emitted('update:visible')).toBeUndefined()
    expect(ElMessage.success).not.toHaveBeenCalled()
    expect(studentPrivacyAPI.getPrintNotebookFiles).toHaveBeenCalledTimes(2)
  })

  it.each([
    { ...purgeResult, printNotebookCleanup: { status: 'UNKNOWN', pendingFiles: null } },
    { studentId: 3 },
    { ...purgeResult, printNotebookCleanup: { status: 'COMPLETED', pendingFiles: 1 } },
    { ...purgeResult, printNotebooks: undefined },
    { ...purgeResult, printNotebookDeletionBatchId: undefined },
  ])('never infers completion from unknown or incomplete purge results: %j', async result => {
    vi.mocked(studentPrivacyAPI.purge).mockResolvedValue({ data: result } as never)
    const wrapper = await mountDialog()
    await reviewPurge(wrapper)
    await confirmPurge(wrapper)
    await wrapper.get('[data-test="purge-privacy"]').trigger('click')
    await flushPromises()
    expect(wrapper.get('[data-test="purge-result-notice"]').text()).toContain('완료로 판단하지')
    expect(ElMessage.success).not.toHaveBeenCalled()
    expect(ElMessage.warning).toHaveBeenCalled()
    expect(wrapper.emitted('update:visible')).toBeUndefined()
    expect(wrapper.find('[data-test="purge-privacy"]').exists()).toBe(false)
  })

  it('offers global file cleanup without a selected student and requires the exact cleanup job ID', async () => {
    vi.mocked(studentPrivacyAPI.getExpired).mockResolvedValue({ data: [] } as never)
    vi.mocked(studentPrivacyAPI.getPrintNotebookFiles).mockResolvedValueOnce({ data: [fileDeletion] } as never)
    const wrapper = await mountDialog(null)
    expect(wrapper.text()).toContain('개인정보 파기·파일 정리')
    expect(wrapper.get('[data-test="print-notebook-file-12"]').text()).toContain('시도 2회')
    expect(wrapper.get('[data-test="print-notebook-file-12"]').text()).toContain('파일 삭제 실패 — 서버 저장 위치·접근 권한 확인 필요')
    expect(wrapper.get('[data-test="external-file-notice"]').text()).toContain('워커 PC에 남은 파일, 출력물과 백업')
    expect(wrapper.get('[data-test="retry-print-notebook-file-12"]').attributes('disabled')).toBeDefined()
    await wrapper.get('[data-test="print-notebook-file-confirmation-12"]').setValue('012')
    expect(wrapper.get('[data-test="retry-print-notebook-file-12"]').attributes('disabled')).toBeDefined()
    await wrapper.get('[data-test="print-notebook-file-confirmation-12"]').setValue('12')
    await wrapper.get('[data-test="retry-print-notebook-file-12"]').trigger('click')
    await flushPromises()
    expect(studentPrivacyAPI.retryPrintNotebookFile).toHaveBeenCalledExactlyOnceWith(12, 12)
    expect(wrapper.find('[data-test="print-notebook-file-12"]').exists()).toBe(false)
    expect(wrapper.get('[data-test="no-print-notebook-files"]').text()).toContain('등록된 정리 대기가 없습니다')
    expect(ElMessage.success).toHaveBeenCalledWith('서버 ZIP 정리를 완료했습니다.')
  })

  it('does not report file cleanup complete on failure, pending or unknown results and allows a fresh lookup', async () => {
    vi.mocked(studentPrivacyAPI.getPrintNotebookFiles).mockResolvedValue({ data: [fileDeletion] } as never)
    vi.mocked(studentPrivacyAPI.retryPrintNotebookFile)
      .mockRejectedValueOnce({ response: { data: { message: '파일 정리 실패' } } })
      .mockResolvedValueOnce({ data: { status: 'PENDING', pendingFiles: 1 } } as never)
      .mockResolvedValueOnce({ data: { status: 'UNKNOWN', pendingFiles: null } } as never)
      .mockResolvedValueOnce({ data: {} } as never)
    const wrapper = await mountDialog(null)
    await wrapper.get('[data-test="print-notebook-file-confirmation-12"]').setValue('12')
    await wrapper.get('[data-test="retry-print-notebook-file-12"]').trigger('click')
    await flushPromises()
    expect(wrapper.get('[data-test="print-notebook-files-error"]').text()).toContain('파일 정리 실패')
    expect(wrapper.get('[data-test="retry-print-notebook-file-12"]').attributes('disabled')).toBeDefined()
    await wrapper.get('[data-test="refresh-print-notebook-files"]').trigger('click')
    await flushPromises()
    for (const expected of ['아직 정리 대기', '결과를 확인하지 못했습니다', '결과를 확인하지 못했습니다']) {
      await wrapper.get('[data-test="print-notebook-file-confirmation-12"]').setValue('12')
      await wrapper.get('[data-test="retry-print-notebook-file-12"]').trigger('click')
      await flushPromises()
      expect(wrapper.get('[data-test="print-notebook-files-notice"]').text()).toContain(expected)
    }
    expect(ElMessage.success).not.toHaveBeenCalled()
  })

  it('treats an unreadable queue as unknown and ignores a late response after the dialog closes', async () => {
    vi.mocked(studentPrivacyAPI.getPrintNotebookFiles).mockResolvedValueOnce({ data: [{}] } as never)
    const wrapper = await mountDialog(null)
    expect(wrapper.get('[data-test="print-notebook-files-error"]').text()).toContain('완료된 것으로 판단하지 마세요')
    expect(wrapper.find('[data-test="no-print-notebook-files"]').exists()).toBe(false)
    const pending = deferred<{ data: typeof fileDeletion[] }>()
    vi.mocked(studentPrivacyAPI.getPrintNotebookFiles).mockReturnValueOnce(pending.promise as never)
    await wrapper.get('[data-test="refresh-print-notebook-files"]').trigger('click')
    await wrapper.setProps({ visible: false })
    pending.resolve({ data: [fileDeletion] })
    await flushPromises()
    expect(wrapper.text()).not.toContain('정리 작업 #12')
    await wrapper.setProps({ visible: true })
    await flushPromises()
    expect(wrapper.find('[data-test="print-notebook-file-12"]').exists()).toBe(false)
    expect(wrapper.find('[data-test="print-notebook-files-error"]').exists()).toBe(false)
  })
})
