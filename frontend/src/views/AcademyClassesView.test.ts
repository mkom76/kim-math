import { createPinia } from 'pinia'
import { flushPromises, mount } from '@vue/test-utils'
import { expect, it, vi } from 'vitest'
import { useAuthStore } from '@/stores/auth'
import { academyClassAPI } from '@/api/client'
import AcademyClassesView from './AcademyClassesView.vue'

vi.mock('vue-router', () => ({ useRouter: () => ({ push: vi.fn() }) }))
vi.mock('element-plus', () => ({ ElMessage: { warning: vi.fn(), success: vi.fn(), error: vi.fn() }, ElMessageBox: {} }))
vi.mock('@/api/client', () => ({
  academyAPI: { getAcademies: async () => ({ data: [{ id: 1, name: '학원' }] }) },
  academyClassAPI: {
    getAcademyClasses: async () => ({ data: [] }),
    ownerOptions: async () => ({ data: [{ id: 7, name: '담당 교사' }] }),
    createAcademyClass: vi.fn(),
  },
}))

it('requires a selected teacher when an assistant creates a class in the current academy', async () => {
  const pinia = createPinia()
  const auth = useAuthStore(pinia)
  auth.role = 'TEACHER'
  auth.activeRole = 'ASSISTANT'
  auth.activeAcademyId = 1
  const slot = { template: '<div><slot /></div>' }
  const wrapper = mount(AcademyClassesView, {
    global: {
      plugins: [pinia],
      directives: { loading: () => {} },
      stubs: {
        ElCard: slot, ElForm: slot, ElFormItem: slot, ElTable: true, ElTableColumn: true,
        ElRadioGroup: true, ElRadioButton: true, ElPagination: true, ElTimePicker: true,
        Grid: true, Search: true, Plus: true, Calendar: true, ElIcon: true, ElDivider: true,
        ElButton: { template: '<button><slot /></button>' },
        ElDialog: { props: ['modelValue'], template: '<section v-if="modelValue"><slot /><slot name="footer" /></section>' },
        ElInput: { template: '<input @input="$emit(\'update:modelValue\', $event.target.value)" />' },
        ElSelect: { template: '<select @change="$emit(\'update:modelValue\', Number($event.target.value))"><slot /></select>' },
        ElOption: { props: ['label', 'value'], template: '<option :value="value">{{ label }}</option>' },
      },
    },
  })
  await wrapper.get('button').trigger('click')
  await flushPromises()
  expect(wrapper.get('section').text()).toContain('담당 교사')
  await wrapper.get('section input').setValue('새 반')
  const submit = wrapper.get('section button:last-child')
  await submit.trigger('click')
  expect(academyClassAPI.createAcademyClass).not.toHaveBeenCalled()
  await wrapper.get('select[placeholder="담당 선생님 선택"]').setValue('7')
  await submit.trigger('click')
  await flushPromises()
  expect(academyClassAPI.createAcademyClass).toHaveBeenCalledWith(
    expect.objectContaining({ name: '새 반', academyId: 1, ownerTeacherId: 7 }),
  )
  expect(wrapper.find('section').exists()).toBe(false)
  wrapper.unmount()
})
