import { flushPromises, mount } from '@vue/test-utils'
import { expect, it, vi } from 'vitest'
import GuardianInviteCard from './GuardianInviteCard.vue'

vi.mock('@/api/client', () => ({
  guardianAPI: { getLinkStatus: async () => ({ data: { activeCount: 1 } }) },
}))

it('keeps linked guardians visible without offering students an invitation action', async () => {
  const wrapper = mount(GuardianInviteCard, {
    global: {
      stubs: {
        ElCard: { template: '<section><slot /></section>' },
        ElButton: { template: '<button><slot /></button>' },
      },
    },
  })
  await flushPromises()
  expect(wrapper.text()).toContain('담당 선생님께 요청')
  expect(wrapper.text()).toContain('보호자 계정 1개')
  expect(wrapper.findAll('button').map(button => button.text())).toEqual(['보호자 연결 해제'])
})
