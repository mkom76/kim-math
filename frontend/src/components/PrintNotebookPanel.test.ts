import { mount, flushPromises } from '@vue/test-utils'
import { describe, it, expect, vi, afterEach } from 'vitest'
import Panel from './PrintNotebookPanel.vue'
import { ElMessage } from 'element-plus'
const prompt = vi.hoisted(() => vi.fn())
const api = vi.hoisted(() => ({ get: vi.fn(), post: vi.fn(), delete: vi.fn() }))
vi.mock('@/api/client', () => ({ default: api }))
vi.mock('element-plus', () => ({
  ElMessage: { warning: vi.fn(), success: vi.fn(), error: vi.fn() },
  ElMessageBox: { prompt, confirm: vi.fn() },
}))
const stubs = {
  'el-button': {
    template: '<button :disabled="$attrs.disabled" @click="$emit(\'click\')"><slot/></button>',
  },
  'el-dialog': { props: ['modelValue'], template: '<section v-if="modelValue"><slot/></section>' },
  'el-alert': { props: ['title'], template: '<div>{{title}}<slot/></div>' },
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

it('copies the exact registration token and reports clipboard failure', async () => {
  const key = '11111111-1111-1111-1111-111111111111.' + 'a'.repeat(43)
  api.get.mockResolvedValue({ data: [] })
  api.post.mockResolvedValue({ data: { token: key } })
  prompt.mockResolvedValue({ value: 'Test PC', action: 'confirm' })
  const writeText = vi.fn().mockResolvedValue(undefined)
  vi.stubGlobal('navigator', { clipboard: { writeText } })
  const w = mount(Panel, { props: { testId: 289, roster: [] }, global: { stubs } })
  try {
    await w.find('button').trigger('click')
    await flushPromises()
    await w.findAll('button').find(b => b.text() === '이 반의 제작 PC 등록')!.trigger('click')
    await flushPromises()
    const copy = w.findAll('button').find(b => b.text() === '등록 키 복사')!
    await copy.trigger('click')
    await flushPromises()
    expect(writeText).toHaveBeenCalledWith(key)
    writeText.mockRejectedValueOnce(new Error('denied'))
    await copy.trigger('click')
    await flushPromises()
    expect(ElMessage.error).toHaveBeenCalledWith(expect.stringContaining('복사가 허용되지'))
  } finally { w.unmount(); vi.unstubAllGlobals() }
})

it('requires explicit variant choice when multiple materials are available', async () => {
  api.get.mockImplementation((path: string) => Promise.resolve({data: path.endsWith('/materials') ? [
    {id:'a',version:'1',examId:289,title:'A형'}, {id:'s',version:'2',examId:289,title:'S형'}
  ] : []}))
  const w = mount(Panel, {props:{testId:289,roster:[{studentId:1,studentName:'가상',submitted:true}]},global:{stubs}})
  await w.find('button').trigger('click'); await flushPromises()
  expect(w.text()).toContain('0명 선택')
  expect(w.findAll('button').find(b=>b.text()==='선택한 학생 오답노트 제작')!.attributes()).toHaveProperty('disabled')
  w.unmount()
})
