import { mount, flushPromises } from '@vue/test-utils'
import ElementPlus, { ElCascader } from 'element-plus'
import { describe, expect, it } from 'vitest'
import Picker from './HomeworkQuestionTypePicker.vue'

describe('문항 유형트리 수동 선택', () => {
  it('공통수학2에서 역함수를 검색하고 구체적인 유형 ID를 선택한다', async () => {
    const wrapper = mount(Picker, { props: { subjectId: 'MATH-LOW', modelValue: null }, global: { plugins: [ElementPlus], stubs: { 'el-dialog': { template: '<div><slot /><slot name="footer" /></div>' } } } })
    try {
      await wrapper.get('button').trigger('click')
      await wrapper.get('input[aria-label="유형트리 검색"]').setValue('역함수 구하기')
      await flushPromises()
      const leaf = wrapper.findAll('.el-tree-node__label').find(node => node.text() === '역함수 구하기(단순계산)')!
      expect(leaf).toBeDefined()
      await leaf.trigger('click')
      expect(wrapper.emitted('update:modelValue')?.at(-1)).toEqual(['type-967fce1e-3b61-5b2e-a7d3-5d3c120ef11c'])
      expect(wrapper.text()).not.toContain('대수')
    } finally { wrapper.unmount() }
  })
  it('등록 후 읽기 전용 상태에서는 유형을 바꾸지 않는다', async () => {
    const wrapper = mount(Picker, { props: { disabled: true, subjectId: 'MATH-LOW' }, global: { plugins: [ElementPlus] } })
    try {
      expect(wrapper.text()).not.toContain('유형트리에서 선택')
      wrapper.findComponent(ElCascader).vm.$emit('change', 'type-967fce1e-3b61-5b2e-a7d3-5d3c120ef11c')
      expect(wrapper.emitted('update:modelValue')).toBeUndefined()
    } finally { wrapper.unmount() }
  })
})
