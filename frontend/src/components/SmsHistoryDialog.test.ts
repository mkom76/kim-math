import { createPinia } from 'pinia'
import { flushPromises, mount } from '@vue/test-utils'
import { expect, it, vi } from 'vitest'
import { useAuthStore } from '@/stores/auth'
import { smsAPI, type SmsBatch } from '@/api/sms'
import SmsHistoryDialog from './SmsHistoryDialog.vue'
import { smsTestStubs } from './smsTestStubs'

vi.mock('@/api/sms', async importOriginal => ({
  ...await importOriginal<typeof import('@/api/sms')>(),
  smsAPI: { getBatches: vi.fn(), getBatch: vi.fn(), send: vi.fn() },
}))

it.each([
  ['TEACHER', 'GENERAL', true, null],
  ['TEACHER', 'DIRECT', true, null],
  ['TEACHER', 'GENERAL', false, 11],
  ['ASSISTANT', 'GENERAL', false, 11],
  ['ASSISTANT', 'DIRECT', false, null],
] as const)('limits draft resumption for %s viewing %s history', async (role, purpose, canResume, assistantClassId) => {
  vi.clearAllMocks()
  const pinia = createPinia()
  const auth = useAuthStore(pinia)
  auth.role = 'TEACHER'
  auth.activeRole = role
  const summary = { id: 1, assistantClassId, status: 'DRAFT', testMode: false, createdAt: '2026-12-21T12:00:00', messageType: 'SMS', recipientCount: 1 } as const
  const draft: SmsBatch = {
    ...summary, sender: '0212345678', purpose,
    recipients: [{ studentId: 3, phone: '010-****-1234', text: '공지', studentName: '학생' }],
    skipped: [],
  }
  vi.mocked(smsAPI.getBatches).mockResolvedValue({ data: [summary] } as never)
  vi.mocked(smsAPI.getBatch).mockResolvedValue({ data: draft } as never)
  const wrapper = mount(SmsHistoryDialog, {
    props: { visible: true },
    global: {
      plugins: [pinia], directives: { loading: () => {} },
      stubs: {
        ...smsTestStubs,
        ElTable: { props: ['data'], emits: ['row-click'], template: '<button data-test="row" @click="$emit(\'row-click\', data[0])">내역</button>' },
      },
    },
  })
  await flushPromises()
  expect(smsAPI.getBatch).not.toHaveBeenCalled()
  await wrapper.get('[data-test="row"]').trigger('click')
  await flushPromises()
  expect(smsAPI.getBatch).toHaveBeenCalledExactlyOnceWith(1)
  const button = wrapper.findAll('button').find(b => b.text() === '미리보기 이어서 확인')
  expect(Boolean(button)).toBe(canResume)
  if (button) await button.trigger('click')
  expect(wrapper.emitted('resume')?.[0]).toEqual(canResume ? [draft] : undefined)
  expect(smsAPI.send).not.toHaveBeenCalled()
})
