import { mount, flushPromises } from '@vue/test-utils'
import { describe, it, expect, vi } from 'vitest'
import Review from './PdfNotebookReview.vue'
import Clip from './NotebookPdfClip.vue'
const api = vi.hoisted(() => ({ get: vi.fn(), post: vi.fn() }))
vi.mock('@/api/client', () => ({ default: api }))

describe('PDF notebook review', () => {
  it('reviews each shared pair once per form and posts only selected graded errors', async () => {
    const regions = [{ page: 1, x: 0, y: 0, width: .9, height: .2 }]
    const form = { id: 'a', version: 'v1', title: 'A', pages: 2, questionPages: 1,
      items: [{ source: '15', questionId: 82, regions }] }
    const preview = { forms: [form, { ...form, id: 's', title: 'S' }], revision: 'r1', errors: { 1:[82], 2:[82] } }
    api.get.mockImplementation((path: string) => Promise.resolve({data: path.endsWith('/pdf') ? preview : new Blob()}))
    api.post.mockResolvedValue({})
    vi.stubGlobal('URL', { createObjectURL: () => 'blob:sample', revokeObjectURL: vi.fn() })
    const wrapper = mount(Review, { props: { testId: 9,
      roster: [1,2,3].map(studentId => ({ studentId, studentName: '학생'+studentId, submitted: true })) } })
    await flushPromises()
    const selects = wrapper.findAll('label select')
    expect(selects).toHaveLength(2)
    for (const select of selects) await select.setValue('s')
    await flushPromises()
    expect(wrapper.text()).toContain('0/1')
    expect(wrapper.text()).toContain('15→1')
    expect(wrapper.get('.submit').attributes('disabled')).toBeDefined()
    for (const side of ['question','solution']) {
      const clip = wrapper.getComponent(Clip)
      expect(clip.props('side')).toBe(side)
      expect(clip.props('source')).toBe('15')
      clip.vm.$emit('confirm',{source:'15', reviewed:true, bounds:{page:side==='question'?1:2}})
      await flushPromises()
    }
    expect(wrapper.text()).toContain('1/1')
    await wrapper.get('.submit').trigger('click')
    await flushPromises()
    expect(api.post).toHaveBeenCalledWith('/tests/9/print-notebooks',expect.objectContaining({
      students:[1,2].map(studentId=>({ studentId,packageId:'s',version:'v1' })),
      pdf:{ revision:'r1', clips:[expect.objectContaining({ importId:'s',questionId:82 })] },
    }))
    expect(wrapper.emitted('created')).toHaveLength(1)
    wrapper.unmount()
    vi.unstubAllGlobals()
  })
})
