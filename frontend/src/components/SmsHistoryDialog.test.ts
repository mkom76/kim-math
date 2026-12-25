import { createPinia } from 'pinia'
import { flushPromises, mount } from '@vue/test-utils'
import { expect, it, vi } from 'vitest'
import { smsAPI, type SmsBatch } from '@/api/sms'
import SmsHistoryDialog from './SmsHistoryDialog.vue'
import { smsTestStubs } from './smsTestStubs'

vi.mock('@/api/sms', async importOriginal => ({
  ...await importOriginal<typeof import('@/api/sms')>(),
  smsAPI: { getBatches: vi.fn(), getBatch: vi.fn(), send: vi.fn() },
}))

it('loads only the selected history item and resumes the draft without sending', async () => {
  const summary = { id: 1, status: 'DRAFT', testMode: false, createdAt: '2026-12-21T12:00:00', messageType: 'SMS', recipientCount: 1 } as const
  const draft: SmsBatch = {
    ...summary, sender: '0212345678', purpose: 'GENERAL',
    recipients: [{ studentId: 3, phone: '010-****-1234', text: '공지', studentName: '학생' }],
    skipped: [],
  }
  vi.mocked(smsAPI.getBatches).mockResolvedValue({ data: [summary] } as never)
  vi.mocked(smsAPI.getBatch).mockResolvedValue({ data: draft } as never)
  const wrapper = mount(SmsHistoryDialog, {
    props: { visible: true },
    global: {
      plugins: [createPinia()], directives: { loading: () => {} },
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
  await wrapper.findAll('button').find(b => b.text() === '미리보기 이어서 확인')!.trigger('click')
  expect(wrapper.emitted('resume')?.[0]).toEqual([draft])
  expect(smsAPI.send).not.toHaveBeenCalled()
})
