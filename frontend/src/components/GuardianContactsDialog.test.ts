import { flushPromises, mount } from '@vue/test-utils'
import ElementPlus from 'element-plus'
import { expect, it, vi } from 'vitest'
import { studentAPI, type Student } from '@/api/client'
import GuardianContactsDialog from './GuardianContactsDialog.vue'

vi.mock('@/api/client', () => ({
  studentAPI: { guardianContactHistory: vi.fn(), updateGuardianContacts: vi.fn() },
}))

it('requires a new primary after removal and clears SMS for a replacement number', async () => {
  const student: Student = {
    id: 10, name: '김학생', school: '고등학교', grade: '고1', guardianContactVersion: 5,
    guardianContacts: [
      { id: 'a', name: '아버지', phone: '010-1111-2222', primary: true, smsEnabled: false },
      { id: 'b', name: '어머니', phone: '010-2222-3333', primary: false, smsEnabled: true },
      { id: 'c', name: '할머니', phone: '010-3333-4444', primary: false, smsEnabled: true },
    ],
  }
  vi.mocked(studentAPI.guardianContactHistory).mockResolvedValue({ data: [] } as never)
  vi.mocked(studentAPI.updateGuardianContacts).mockResolvedValue({
    data: { updated: 1, revokedInvitations: 0, consentLinks: [] },
  } as never)
  const wrapper = mount(GuardianContactsDialog, {
    props: { student, roster: [student] },
    global: { plugins: [ElementPlus] },
    attachTo: document.body,
  })
  try {
    await flushPromises()
    expect(wrapper.text()).toContain('보호자 3명 · 문자 수신 2명')
    await wrapper.get('button[aria-label="보호자 1 삭제"]').trigger('click')
    const save = wrapper.get('[data-test="save-contacts"]')
    expect(save.attributes()).toHaveProperty('disabled')
    expect(wrapper.text()).toContain('대표 보호자를 한 명 지정')
    await wrapper.findAll('input[type="radio"]')[1]!.setValue(true)
    await wrapper.findAll('input[type="tel"]')[0]!.setValue('01099998888')
    expect(wrapper.text()).toContain('보호자 2명 · 문자 수신 1명')
    expect(wrapper.text()).toContain('연락처 1개가 삭제됩니다')
    await save.trigger('click')
    await flushPromises()
    expect(studentAPI.updateGuardianContacts).toHaveBeenCalledExactlyOnceWith([{
      studentId: 10, studentName: '김학생', version: 5, removedIds: ['a'],
      contacts: [
        { id: 'b', name: '어머니', phone: '010-9999-8888', primary: false, smsEnabled: false },
        { id: 'c', name: '할머니', phone: '010-3333-4444', primary: true, smsEnabled: true },
      ],
    }])
    expect(wrapper.emitted('saved')).toHaveLength(1)
    expect(student.guardianContacts).toHaveLength(3)
  } finally {
    wrapper.unmount()
  }
})
