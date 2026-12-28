import { createPinia } from 'pinia'
import { flushPromises, mount } from '@vue/test-utils'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { useAuthStore } from '@/stores/auth'
import { guardianAPI, academyAPI, academyClassAPI, studentAPI, type Student } from '@/api/client'
import StudentsView from './StudentsView.vue'
import { headers } from '@/components/guardianContacts'
import write from 'write-excel-file/browser'

vi.mock('vue-router', () => ({ useRouter: () => ({ push: vi.fn() }) }))
vi.mock('@/api/client', () => ({
  guardianAPI: { createInvitation: vi.fn() },
  studentAPI: { updateGuardianContacts: vi.fn(), guardianContactHistory: vi.fn(), getStudents: vi.fn(), createStudent: vi.fn(), updateStudent: vi.fn(), resetPin: vi.fn() },
  studentAccountMergeAPI: { getCandidates: vi.fn(), preview: vi.fn(), merge: vi.fn() },
  studentPrivacyAPI: { getExpired: vi.fn(), preview: vi.fn(), purge: vi.fn(), withdraw: vi.fn(), restore: vi.fn() },
  kakaoUnlinkAPI: { getJobs: vi.fn(), retry: vi.fn() },
  academyAPI: { getAcademies: vi.fn() },
  academyClassAPI: { getAcademyClasses: vi.fn() },
}))
vi.mock('element-plus', () => ({ ElMessage: { success: vi.fn(), error: vi.fn() }, ElMessageBox: { confirm: vi.fn() } }))

const guardian = { id: 'g1', name: '기존', phone: '010-2222-1111', primary: true, smsEnabled: true }
const student: Student = {
  guardianContacts: [guardian],
  guardianContactVersion: 0, parentPhone: '010-2222-1111',
  id: 3, name: '김학생', grade: '고1', school: '고등학교', academyId: 1,
  classId: 11, className: '기본반',
  enrollments: [
    { classId: 11, className: '기본반', status: 'ACTIVE', canManage: true },
    { classId: 12, className: '심화반', status: 'ACTIVE', canManage: true },
  ],
}
const slotStub = { template: '<div><slot /></div>' }
const dialogStub = { props: ['modelValue', 'title'], template: '<section v-if="modelValue" :aria-label="title"><slot /><slot name="footer" /></section>' }
const buttonStub = { props: ['disabled'], template: '<button :disabled="disabled"><slot /></button>' }
const inputStub = {
  props: ['modelValue', 'placeholder', 'readonly'], emits: ['update:modelValue'],
  template: '<div><input :value="modelValue" :placeholder="placeholder" :readonly="readonly" @input="$emit(\'update:modelValue\', $event.target.value)" /><slot name="append" /></div>',
}
const selectStub = {
  props: ['modelValue'], emits: ['update:modelValue'],
  template: '<select :value="modelValue" @change="$emit(\'update:modelValue\', Number($event.target.value))"><slot /></select>',
}

async function mountView(role: 'TEACHER' | 'ACADEMY_ADMIN' | 'ASSISTANT' = 'TEACHER', row: Student = student) {
  const pinia = createPinia()
  const authStore = useAuthStore(pinia)
  authStore.role = 'TEACHER'
  authStore.activeRole = role
  authStore.activeAcademyId = 1
  const wrapper = mount(StudentsView, {
    global: {
      plugins: [pinia],
      directives: { loading: () => {} },
      stubs: {
        SmsComposerDialog: true,
        SmsHistoryDialog: true,
        StudentBulkImportDialog: true,
        StudentEnrollmentDialog: true,
        StudentAccountMergeDialog: true,
        StudentPrivacyDialog: true,
        KakaoUnlinkDialog: true,
        ElCard: slotStub, ElCheckbox: slotStub, ElRow: slotStub, ElCol: slotStub, ElIcon: slotStub, ElTag: slotStub,
        ElTable: slotStub,
        ElTableColumn: { setup: () => ({ student: row }), template: '<div><slot :row="student" /></div>' },
        ElForm: slotStub, ElFormItem: slotStub,
        ElDialog: dialogStub, ElButton: buttonStub,
        ElSelect: selectStub,
        ElOption: { props: ['value', 'label'], template: '<option :value="value">{{ label }}</option>' },
        ElInput: inputStub, ElAlert: slotStub, ElAvatar: true, ElPagination: true,
        School: true, OfficeBuilding: true, Edit: true, Delete: true,
      },
    },
  })
  await flushPromises()
  return wrapper
}

describe('StudentsView enrollment management', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    vi.mocked(studentAPI.getStudents).mockResolvedValue({ data: { content: [student] } } as never)
    vi.mocked(studentAPI.updateStudent).mockResolvedValue({ data: student } as never)
    vi.mocked(academyAPI.getAcademies).mockResolvedValue({ data: [{ id: 1, name: '학원' }] } as never)
    vi.mocked(academyClassAPI.getAcademyClasses).mockResolvedValue({ data: [{ id: 11, name: '기본반', academyId: 1 }] } as never)
  })

  it('selects active students in the filtered class, counts distinct primary numbers and clears on filter changes', async () => {
    const active: Student = { ...student, status: 'ACTIVE',
      enrollments: [{ classId: 11, className: '기본반', status: 'ACTIVE', canManage: true, canInviteGuardian: true }] }
    const rows = [active, { ...active, id: 4 }, { ...active, id: 5, parentPhone: '010-1111-9988',
      guardianContacts: [{ ...guardian, smsEnabled: false }, { ...guardian, primary: false }] },
      { ...active, id: 6, withdrawnAt: '2026-11-15' },
      { ...active, id: 7, enrollments: [{ classId: 12, className: '다른반', status: 'ACTIVE', canInviteGuardian: true }] }]
    vi.mocked(studentAPI.getStudents).mockResolvedValue({ data: { content: rows } } as never)
    const wrapper = await mountView('TEACHER', active)
    await wrapper.get('[data-test="sms-row"]').trigger('change')
    expect(wrapper.text()).toContain('1명 선택')
    await wrapper.get('[data-test="student-class-filter"]').setValue('11')
    expect(wrapper.get('[data-test="open-parent-sms"]').attributes('disabled')).toBeDefined()
    await wrapper.get('[data-test="select-for-sms"]').trigger('click')
    expect(wrapper.text()).toContain('3명 선택 · 수신 가능한 대표번호 1개')
    await wrapper.get('[data-test="open-parent-sms"]').trigger('click')
    const composer = wrapper.findComponent({ name: 'SmsComposerDialog' })
    expect(composer.props('visible')).toBe(true)
    expect(composer.props('studentIds')).toEqual([3, 4, 5])
    expect(composer.props('direct')).toBe(false)
    await wrapper.get('[data-test="open-direct-sms"]').trigger('click')
    expect(composer.props('direct')).toBe(true)
    expect(composer.props('studentIds')).toEqual([])
  })

  it('supports own and assigned class SMS without address book access', async () => {
    const assigned: Student = { id: 3, name: '학생', grade: '고1', school: '고등학교', status: 'ACTIVE', academyId: 1,
      enrollments: [{ classId: 11, className: '기본반', status: 'ACTIVE', canManage: false, canInviteGuardian: false }] }
    const completed: Student = { ...assigned, id: 4,
      enrollments: [{ classId: 11, className: '기본반', status: 'COMPLETED', canManage: false }] }
    vi.mocked(studentAPI.getStudents).mockResolvedValue({ data: { content: [
      assigned, completed, { ...assigned, id: 5, withdrawnAt: '2026-11-15' }, { ...assigned, id: 6, academyId: 2 },
    ] } } as never)
    const assistant = await mountView('ASSISTANT', assigned)
    expect(assistant.find('[data-test="sms-row"]').exists()).toBe(true)
    await assistant.get('[data-test="select-for-sms"]').trigger('click')
    await assistant.get('[data-test="open-parent-sms"]').trigger('click')
    expect(assistant.findComponent({ name: 'SmsComposerDialog' }).props('assistantClassId')).toBeUndefined()
    await assistant.get('[data-test="student-class-filter"]').setValue('11')
    expect(assistant.find('[data-test="sms-row"]').exists()).toBe(true)
    await assistant.get('[data-test="select-for-sms"]').trigger('click')
    expect(assistant.text()).toContain('수신 가능 건수는 미리보기')
    expect(assistant.text()).not.toContain('수신 가능한 대표번호 0개')
    await assistant.get('[data-test="open-parent-sms"]').trigger('click')
    const composer = assistant.findComponent({ name: 'SmsComposerDialog' })
    expect(composer.props('assistantClassId')).toBe(11)
    expect(composer.props('studentIds')).toEqual([3])
    expect(composer.props('direct')).toBe(false)
    await assistant.get('[data-test="open-direct-sms"]').trigger('click')
    const directComposer = assistant.findComponent({ name: 'SmsComposerDialog' })
    expect(directComposer.props('direct')).toBe(true)
    expect(directComposer.props('assistantClassId')).toBeUndefined()
    expect(assistant.find('[data-test="sms-history"]').exists()).toBe(true)
    expect(assistant.find('[data-test="edit-contacts"]').exists()).toBe(false)
    expect(assistant.find('[data-test="bulk-contacts"]').exists()).toBe(false)
    const ended = await mountView('ASSISTANT', completed)
    await ended.get('[data-test="student-class-filter"]').setValue('11')
    expect(ended.find('[data-test="sms-row"]').exists()).toBe(false)
  })

  it('issues only for a managed student and copies the invitation without the PIN', async () => {
    const target: Student = {
      ...student, status: 'ACTIVE', parentPhone: '010-0000-9876',
      enrollments: [{ classId: 11, className: '기본반', status: 'ACTIVE', canManage: true }],
    }
    const writeText = vi.fn().mockResolvedValue(undefined)
    vi.stubGlobal('navigator', { clipboard: { writeText } })
    try {
      const selector = '[data-test="guardian-invite"]'
      expect((await mountView('TEACHER', target)).find(selector).exists()).toBe(false)
      expect((await mountView('ACADEMY_ADMIN', target)).find(selector).exists()).toBe(true)
      target.enrollments![0]!.canInviteGuardian = true
      expect((await mountView('ASSISTANT', target)).find(selector).exists()).toBe(false)
      const wrapper = await mountView('TEACHER', target)
      await wrapper.get(selector).trigger('click')
      expect(guardianAPI.createInvitation).not.toHaveBeenCalled()
      vi.mocked(guardianAPI.createInvitation).mockRejectedValueOnce(new Error('denied'))
        .mockResolvedValueOnce({ data: { invitationUrl: 'https://example.test/guardian/join#once', expiresAt: '2027-01-01' } } as never)
      await wrapper.get('[data-test="issue-invite"]').trigger('click')
      await flushPromises()
      expect(wrapper.find('[data-test="copy-invite"]').exists()).toBe(false)
      await wrapper.get('[data-test="issue-invite"]').trigger('click')
      await flushPromises()
      expect(guardianAPI.createInvitation).toHaveBeenLastCalledWith(3)
      await wrapper.get('[data-test="copy-invite"]').trigger('click')
      expect(writeText).toHaveBeenCalledWith(expect.stringContaining('/guardian/join#once'))
      expect(writeText).not.toHaveBeenCalledWith(expect.stringContaining('9876'))
    } finally {
      vi.unstubAllGlobals()
    }
  })

  it('opens contact entry from an invitation for a student without a phone', async () => {
    vi.mocked(studentAPI.guardianContactHistory).mockResolvedValue({ data: [] } as never)
    const wrapper = await mountView('ACADEMY_ADMIN', { ...student, status: 'ACTIVE', parentPhone: undefined, guardianContacts: [] })
    await wrapper.get('[data-test="guardian-invite"]').trigger('click')
    await wrapper.get('[data-test="register-contact"]').trigger('click')
    expect(wrapper.find('section[aria-label="보호자 연락처"]').exists()).toBe(true)
    expect(wrapper.find('section[aria-label="학부모 초대"]').exists()).toBe(false)
    expect(guardianAPI.createInvitation).not.toHaveBeenCalled()
  })

  it('shows all ongoing memberships and edits basic information without a class assignment', async () => {
    const wrapper = await mountView()
    expect(wrapper.text()).toContain('기본반')
    expect(wrapper.text()).toContain('심화반')
    await wrapper.get('[data-test="edit-student"]').trigger('click')
    await wrapper.get('[data-test="submit-student"]').trigger('click')
    await flushPromises()

    expect(studentAPI.updateStudent).toHaveBeenCalledExactlyOnceWith(3, {
      name: '김학생', grade: '고1', school: '고등학교', academyId: 1,
    })
    expect(studentAPI.updateStudent).not.toHaveBeenCalledWith(3, expect.objectContaining({ classId: expect.anything() }))
    expect(studentAPI.getStudents).toHaveBeenCalledTimes(2)
  })

  it('adds several contacts, switches primary, sets SMS and leaves PIN and student profile intact', async () => {
    vi.mocked(studentAPI.guardianContactHistory).mockResolvedValue({ data: [] } as never)
    vi.mocked(studentAPI.updateGuardianContacts).mockResolvedValue({ data: { updated: 1 } } as never)
    const wrapper = await mountView()
    expect(wrapper.get('[data-test="edit-contacts"]').text()).toBe('010-****-**11')
    await wrapper.get('[data-test="edit-contacts"]').trigger('click')
    const dialog = wrapper.get('section[aria-label="보호자 연락처"]')
    expect(dialog.findAll('input')[1]!.element.value).toBe('010-2222-1111')
    const add = dialog.get('[data-test="add-contact"]')
    for (const phone of ['01033334444', '01055556666', '01077778888']) {
      await add.trigger('click')
      await dialog.findAll('input[placeholder="010-0000-0000"]').at(-1)!.setValue(phone)
    }
    expect(dialog.findAll('fieldset')).toHaveLength(4)
    await dialog.findAll('input[type="radio"]')[3]!.setValue(true)
    await dialog.findAll('input[type="checkbox"]')[2]!.setValue(true)
    await dialog.get('[data-test="save-contacts"]').trigger('click')
    await flushPromises()
    expect(studentAPI.updateGuardianContacts).toHaveBeenCalledExactlyOnceWith([
      { studentId: 3, studentName: '김학생', version: 0, removedIds: [], contacts: [
        { ...guardian, primary: false },
        { name: null, phone: '010-3333-4444', primary: false, smsEnabled: false },
        { name: null, phone: '010-5555-6666', primary: false, smsEnabled: true },
        { name: null, phone: '010-7777-8888', primary: true, smsEnabled: false },
      ] },
    ])
    expect(studentAPI.updateStudent).not.toHaveBeenCalled()
    expect(studentAPI.resetPin).not.toHaveBeenCalled()
    expect(studentAPI.getStudents).toHaveBeenCalledTimes(2)
    const assistant = await mountView('ASSISTANT')
    expect(assistant.find('[data-test="edit-contacts"]').exists()).toBe(false)
    expect(assistant.find('[data-test="bulk-contacts"]').exists()).toBe(false)
  })

  it('blocks the whole batch on preview errors and resets SMS when a number changes', async () => {
    vi.mocked(studentAPI.updateGuardianContacts).mockResolvedValue({ data: { updated: 1 } } as never)
    const wrapper = await mountView('ACADEMY_ADMIN')
    await wrapper.get('[data-test="bulk-contacts"]').trigger('click')
    const dialog = wrapper.get('section[aria-label="보호자 연락처 일괄 수정"]')
    const paste = dialog.get('details input')
    const preview = dialog.get('details button')
    const save = dialog.get('[data-test="save-contacts"]')
    await paste.setValue('3\t김학생\t\t01033')
    await preview.trigger('click')
    expect(dialog.text()).toContain('오류 1명')
    expect(save.attributes()).toHaveProperty('disabled')
    await paste.setValue('3\t김학생\t\t01033334444\t\t\t\tg1\t0')
    await preview.trigger('click')
    expect(dialog.text()).toContain('010-2222-1111 · 대표 · 문자 수신 → 기존 · 010-3333-4444 · 대표 · 문자 미수신')
    await save.trigger('click')
    await flushPromises()
    expect(studentAPI.updateGuardianContacts).toHaveBeenCalledExactlyOnceWith([
      { studentId: 3, studentName: '김학생', version: 0, removedIds: [],
        contacts: [{ ...guardian, phone: '010-3333-4444', smsEnabled: false }] },
    ])
    expect(studentAPI.resetPin).not.toHaveBeenCalled()
  })

  it('downloads the current roster as an XLSX from the bulk editor', async () => {
    const wrapper = await mountView()
    await wrapper.get('[data-test="bulk-contacts"]').trigger('click')
    const createObjectURL = vi.fn(() => 'blob:guardian-template')
    const revokeObjectURL = vi.fn()
    const click = vi.spyOn(HTMLAnchorElement.prototype, 'click').mockImplementation(() => {})
    vi.stubGlobal('URL', class extends URL {
      static createObjectURL = createObjectURL
      static revokeObjectURL = revokeObjectURL
    })
    try {
      await wrapper.findAll('button').find(button => button.text() === '엑셀 양식 받기')!.trigger('click')
      await vi.waitFor(() => expect(click).toHaveBeenCalledOnce())
      expect(click.mock.instances[0]).toHaveProperty('download', '보호자-연락처.xlsx')
      expect(createObjectURL).toHaveBeenCalledWith(expect.any(Blob))
      await vi.waitFor(() => expect(revokeObjectURL).toHaveBeenCalledWith('blob:guardian-template'))
    } finally {
      click.mockRestore()
      vi.unstubAllGlobals()
    }
  })

  it('reads an actual XLSX file, previews both values and presents a replacement consent link after save', async () => {
    const fileData = await write([
      headers.map(value => ({ value })),
      [{ value: 3 }, { value: '김학생' }, null, { value: 1033334444 }, null, null, null, { value: 'g1' }, { value: 0 }],
      [{ value: 3 }, { value: '김학생' }, null, { value: '010-5555-6666' }, null, { value: 'O' }, null, null, { value: 0 }],
    ]).toArrayBuffer()
    const file = new File([fileData], '연락처.xlsx')
    // jsdom does not implement Blob.arrayBuffer in all versions.
    if (!file.arrayBuffer) Object.defineProperty(file, 'arrayBuffer', { value: async () => fileData })
    vi.mocked(studentAPI.updateGuardianContacts).mockResolvedValue({ data: {
      updated: 1, revokedInvitations: 1, consentLinks: [{ studentId: 3, studentName: '김학생', token: 'new-link' }],
    } } as never)
    const wrapper = await mountView()
    await wrapper.get('[data-test="bulk-contacts"]').trigger('click')
    const input = wrapper.get('input[type="file"]')
    Object.defineProperty(input.element, 'files', { value: [file] })
    await input.trigger('change')
    await vi.waitFor(() => expect(wrapper.text()).toContain('변경 1명'))
    expect(wrapper.text()).toContain('010-5555-6666')
    expect(studentAPI.updateGuardianContacts).not.toHaveBeenCalled()
    await wrapper.get('[data-test="save-contacts"]').trigger('click')
    await flushPromises()
    expect(studentAPI.updateGuardianContacts).toHaveBeenCalledExactlyOnceWith([
      { studentId: 3, studentName: '김학생', version: 0, removedIds: [], contacts: [
        { ...guardian, phone: '010-3333-4444', smsEnabled: false },
        { name: null, phone: '010-5555-6666', primary: false, smsEnabled: true },
      ] },
    ])
    expect(wrapper.get('input[readonly]').element).toHaveProperty('value', window.location.origin + '/consent/new-link')
  })

  it('limits privacy management and expired student lookup to academy admins', async () => {
    const teacher = await mountView()
    const admin = await mountView('ACADEMY_ADMIN')
    expect(teacher.find('[data-test="student-privacy"]').exists()).toBe(false)
    expect(teacher.find('[data-test="expired-students"]').exists()).toBe(false)
    expect(admin.find('[data-test="student-privacy"]').exists()).toBe(true)
    expect(admin.find('[data-test="expired-students"]').exists()).toBe(true)
    expect(admin.find('[data-test="delete-student"]').exists()).toBe(false)
    await admin.get('[data-test="student-privacy"]').trigger('click')
    expect(admin.findComponent({ name: 'StudentPrivacyDialog' }).props()).toMatchObject({ visible: true, student })
    await admin.get('[data-test="expired-students"]').trigger('click')
    expect(admin.findComponent({ name: 'StudentPrivacyDialog' }).props()).toMatchObject({ visible: true, student: null })
  })

  it('shows a read-only membership action and hides basic edits for assistants', async () => {
    const wrapper = await mountView('ASSISTANT')
    expect(wrapper.text()).toContain('소속 보기')
    expect(wrapper.text()).toContain('학생 추가')
    expect(wrapper.text()).toContain('일괄 등록')
    expect(wrapper.find('[data-test="edit-student"]').exists()).toBe(false)
    expect(wrapper.find('[data-test="student-privacy"]').exists()).toBe(false)
  })

  it('offers Kakao unlink queue management only to academy admins', async () => {
    const admin = await mountView('ACADEMY_ADMIN')
    const teacher = await mountView('TEACHER')
    const assistant = await mountView('ASSISTANT')
    expect(teacher.find('[data-test="kakao-unlink-jobs"]').exists()).toBe(false)
    expect(assistant.find('[data-test="kakao-unlink-jobs"]').exists()).toBe(false)
    await admin.get('[data-test="kakao-unlink-jobs"]').trigger('click')
    expect(admin.findComponent({ name: 'KakaoUnlinkDialog' }).props('visible')).toBe(true)
  })

  it.each([null, 'parent-token'])('shows registration details for consent token %s', async (consentToken) => {
    vi.mocked(studentAPI.createStudent).mockResolvedValue({ data: {
      ...student, id: 4, parentName: '보호자', parentPhone: '010-1234-5678', consentToken,
    } } as never)
    const wrapper = await mountView()
    await wrapper.findAll('button').find(button => button.text() === '학생 추가')!.trigger('click')
    await wrapper.get('input[placeholder="학생명을 입력하세요"]').setValue('김학생')
    await wrapper.get('input[placeholder="학년을 입력하세요 (예: 중1, 고2)"]').setValue('고1')
    await wrapper.get('input[placeholder="학교명을 입력하세요"]').setValue('고등학교')
    await wrapper.get('input[placeholder="보호자 이름을 입력하세요"]').setValue('보호자')
    await wrapper.get('input[placeholder="010-1234-5678"]').setValue('010-1234-5678')
    await wrapper.findAll('select').at(-1)!.setValue('11')
    await wrapper.get('[data-test="submit-student"]').trigger('click')
    await flushPromises()

    expect(studentAPI.createStudent).toHaveBeenCalledOnce()
    const registrationResult = wrapper.get(`section[aria-label="${consentToken ? '보호자 동의 링크' : '학생 등록 완료'}"]`)
    expect(registrationResult.text()).toContain('첫 로그인 후 학생 본인 동의 화면이 안내되면 동의를 완료해야 서비스를 이용할 수 있습니다')
    expect(registrationResult.text()).toContain('학부모 동의와 학생 본인 동의는 별도 절차입니다')
    expect(registrationResult.text()).not.toContain('바로 로그인')
    if (consentToken) {
      expect(registrationResult.text()).toContain('아래 링크를 보호자에게 전달하세요')
      expect(registrationResult.text()).toContain('학부모 동의 후 학생이 로그인할 수 있습니다')
      expect(wrapper.get('input[readonly]').element).toHaveProperty('value', `${window.location.origin}/consent/parent-token`)
    } else {
      expect(registrationResult.text()).toContain('학부모 동의 링크 없이 학생 ID와 초기 PIN으로 로그인할 수 있습니다')
      expect(registrationResult.text()).toContain('학생 ID: 4')
      expect(registrationResult.text()).toContain('초기 PIN: 5678')
      expect(registrationResult.find('input[readonly]').exists()).toBe(false)
      expect(wrapper.text()).not.toContain('/consent/null')
    }
  })
})
