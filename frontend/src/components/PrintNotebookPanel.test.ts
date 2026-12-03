import { mount, flushPromises } from '@vue/test-utils'
import { describe, it, expect, vi, afterEach } from 'vitest'
import Panel from './PrintNotebookPanel.vue'
const api = vi.hoisted(() => ({ get: vi.fn(), post: vi.fn(), delete: vi.fn() }))
vi.mock('@/api/client', () => ({ default: api }))
vi.mock('element-plus', () => ({
  ElMessage: { warning: vi.fn(), success: vi.fn(), error: vi.fn() },
  ElMessageBox: { prompt: vi.fn(), confirm: vi.fn() },
}))
const stubs = {
  'el-button': {
    template: '<button :disabled="$attrs.disabled" @click="$emit(\'click\')"><slot/></button>',
  },
  'el-dialog': { props: ['modelValue'], template: '<section v-if="modelValue"><slot/></section>' },
  'el-alert': { props: ['title'], template: '<p>{{title}}</p>' },
  'el-select': { template: '<select><slot/></select>' },
  'el-option': { template: '<option/>' },
  'el-divider': true,
}
afterEach(() => {
  vi.clearAllMocks()
})
describe('PrintNotebookPanel', () => {
  it('requests only submitted students and offers ZIP download state', async () => {
    api.get.mockImplementation((path: string) =>
      Promise.resolve({
        data: path.endsWith('/materials')
          ? [{ id: 's8', version: 'a'.repeat(64), title: 'S형', examId: 289 }]
          : path.endsWith('/workers')
            ? []
            : [
                {
                  id: 'job',
                  status: 'NEEDS_REVIEW',
                  students: 1,
                  createdAt: '2026-12-03T00:00:00Z',
                  downloadable: true,
                },
              ],
      }),
    )
    api.post.mockResolvedValue({ data: {} })
    const w = mount(Panel, {
      props: {
        testId: 289,
        roster: [
          { studentId: 1, studentName: '가상 학생', submitted: true },
          { studentId: 2, studentName: '미제출', submitted: false },
        ],
      },
      global: { stubs },
    })
    await w.find('button').trigger('click')
    await flushPromises()
    expect(w.text()).toContain('배치 확인 필요')
    expect(w.text()).toContain('ZIP 다운로드')
    const submit = w.findAll('button').find((b) => b.text() === '선택한 학생 오답노트 제작')!
    await submit.trigger('click')
    await flushPromises()
    expect(api.post.mock.calls[0]![1].students).toEqual([
      { studentId: 1, packageId: 's8', version: 'a'.repeat(64) },
    ])
    w.unmount()
  })
  it('blocks creation without prepared materials', async () => {
    api.get.mockResolvedValue({ data: [] })
    const w = mount(Panel, { props: { testId: 289, roster: [] }, global: { stubs } })
    await w.find('button').trigger('click')
    await flushPromises()
    expect(w.text()).toContain('자료 준비 필요')
    expect(
      w
        .findAll('button')
        .find((b) => b.text() === '선택한 학생 오답노트 제작')!
        .attributes(),
    ).toHaveProperty('disabled')
    w.unmount()
  })
})
