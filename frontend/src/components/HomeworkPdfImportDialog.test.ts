import { flushPromises, mount, type VueWrapper } from '@vue/test-utils'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import ElementPlus, { ElCheckbox, ElSelect, ElRadioGroup } from 'element-plus'
import Dialog from './HomeworkPdfImportDialog.vue'
import { homeworkPdfAPI, type PdfImport } from '@/api/homeworkPdf'
import { homeworkQuestionTypes, homeworkTypeCatalogVersion } from '@/utils/homeworkQuestionTypes'

vi.mock('@/api/homeworkPdf', () => ({ homeworkPdfAPI: { config: vi.fn(), upload: vi.fn(), get: vi.fn(), document: vi.fn(), register: vi.fn(), cancel: vi.fn() } }))
const type = homeworkQuestionTypes.find(item => item.path[0] === '대수')!
const configuration = { enabled: true, ready: true, mock: false, maxBytes: 52428800, maxPages: 100, maxQuestions: 300, catalogVersion: homeworkTypeCatalogVersion, notice: 'PDF 분석 전송 안내' }
const result: PdfImport = { id: 'test-job', state: 'REVIEW', version: 1, homeworkId: null, classId: 10, subjectId: 'ALG', fileName: '숙제.pdf', pageCount: 1, catalogVersion: homeworkTypeCatalogVersion, reviewRequired: false, expiresAt: '', message: '확인 후 등록', questions: [{ id: 'question-id', position: 1, sourceNumber: '101', text: '가상 문항 내용', regions: [{ page: 1, x: 0, y: 0, width: 1, height: 1 }], suggestedTypeId: type.id, confirmedTypeId: null, typePath: [...type.path], reason: '가상 근거', needsReview: false }] }
const wrappers: VueWrapper[] = []
const classes = [{ id: 10, name: '가상 반', academyId: 1 }]
function button(wrapper: VueWrapper, text: string) { return wrapper.findAll('button').find(item => item.text().includes(text))! }
async function open() {
  const wrapper = mount(Dialog, { props: { visible: true, classes, academyId: 1 }, global: { plugins: [ElementPlus], stubs: { HomeworkQuestionTypePicker: true, 'el-dialog': { template: '<div><slot /><slot name="footer" /></div>' } } } })
  wrappers.push(wrapper)
  await flushPromises()
  return wrapper
}
async function chooseAndAnalyze(wrapper: VueWrapper, pages?: string) {
  const input = wrapper.find('input[type=file]')
  Object.defineProperty(input.element, 'files', { configurable: true, value: [new File(['%PDF-1.7'], '숙제.pdf', { type: 'application/pdf' })] })
  await input.trigger('change')
  if (pages) {
    wrapper.findComponent(ElRadioGroup).vm.$emit('update:modelValue', 'selected')
    await flushPromises()
    await wrapper.get('input[aria-label="등록할 PDF 페이지 범위"]').setValue(pages)
  }
  wrapper.findAllComponents(ElSelect)[0]!.vm.$emit('update:modelValue', 10)
  wrapper.findComponent(ElCheckbox).vm.$emit('update:modelValue', true)
  await flushPromises()
  await button(wrapper, '유형 자동 분류').trigger('click')
  await flushPromises()
}
beforeEach(() => {
  vi.clearAllMocks()
  vi.stubGlobal('URL', { createObjectURL: vi.fn(() => 'blob:test-pdf'), revokeObjectURL: vi.fn() })
  vi.mocked(homeworkPdfAPI.config).mockResolvedValue({ data: configuration } as never)
  vi.mocked(homeworkPdfAPI.upload).mockResolvedValue({ data: structuredClone(result) } as never)
  vi.mocked(homeworkPdfAPI.document).mockResolvedValue({ data: new Blob(['%PDF-test'], { type: 'application/pdf' }) } as never)
})
afterEach(() => { wrappers.splice(0).forEach(wrapper => wrapper.unmount()); vi.unstubAllGlobals() })

describe('PDF 숙제 등록 검토', () => {
  it('직접 선택한 유형을 제출하고 유형 변경 뒤에는 확인을 다시 받는다', async () => {
    const chosen = homeworkQuestionTypes.find(item => item.path[0] === '대수' && item.id !== type.id)!
    const wrapper = await open(); await chooseAndAnalyze(wrapper)
    wrapper.findAllComponents(ElCheckbox).at(-1)!.vm.$emit('update:modelValue', true)
    await flushPromises()
    wrapper.findComponent({ name: 'HomeworkQuestionTypePicker' }).vm.$emit('update:modelValue', chosen.id)
    await flushPromises()
    expect(button(wrapper, '문항 숙제 등록').attributes('disabled')).toBeDefined()
    wrapper.findAllComponents(ElCheckbox).at(-1)!.vm.$emit('update:modelValue', true)
    await flushPromises()
    vi.mocked(homeworkPdfAPI.register).mockResolvedValue({ data: { ...result, state: 'REGISTERED', homeworkId: 202 } } as never)
    await button(wrapper, '문항 숙제 등록').trigger('click'); await flushPromises()
    expect(vi.mocked(homeworkPdfAPI.register).mock.calls[0]![1].questions[0]!.typeId).toBe(chosen.id)
  }, 15000)
  it('확대 한도와 묶음 분석 진행 상태를 표시한다', async () => {
    const processing = { ...result, state: 'PROCESSING', pageCount: 34, completedPages: 10, questions: [] }
    vi.mocked(homeworkPdfAPI.upload).mockResolvedValue({ data: processing } as never)
    vi.mocked(homeworkPdfAPI.get).mockResolvedValue({ data: processing } as never)
    const wrapper = await open()
    expect(wrapper.text()).toContain('50MB·100쪽·300문항')
    await chooseAndAnalyze(wrapper)
    expect(wrapper.text()).toContain('10 / 34쪽 분석 완료')
    expect(wrapper.findAll('article')).toHaveLength(0)
  }, 15000)
  it('선택한 페이지 범위를 전송하고 범위를 바꾸면 새 요청 키로 분석한다', async () => {
    vi.mocked(homeworkPdfAPI.upload).mockRejectedValue(new Error('network'))
    const wrapper = await open(); await chooseAndAnalyze(wrapper, '2-3,5')
    expect(vi.mocked(homeworkPdfAPI.upload).mock.calls[0]![5]).toBe('2-3,5')
    await wrapper.get('input[aria-label="등록할 PDF 페이지 범위"]').setValue('2')
    await button(wrapper, '유형 자동 분류').trigger('click'); await flushPromises()
    const calls = vi.mocked(homeworkPdfAPI.upload).mock.calls
    expect(calls[1]![5]).toBe('2')
    expect(calls[0]![3]).not.toBe(calls[1]![3])
  }, 15000)
  // Element Plus widgets need extra rendering time when the full UI suite runs in parallel.
  it('교사 확인 전에는 등록을 막고 원본 번호와 유형 ID를 그대로 제출한다', async () => {
    const wrapper = await open(); await chooseAndAnalyze(wrapper)
    expect(button(wrapper, '문항 숙제 등록').attributes('disabled')).toBeDefined()
    wrapper.findAllComponents(ElCheckbox).at(-1)!.vm.$emit('update:modelValue', true)
    await flushPromises()
    vi.mocked(homeworkPdfAPI.register).mockResolvedValue({ data: { ...result, state: 'REGISTERED', homeworkId: 200 } } as never)
    await button(wrapper, '문항 숙제 등록').trigger('click'); await flushPromises()
    expect(homeworkPdfAPI.register).toHaveBeenCalledWith('test-job', expect.objectContaining({ expectedVersion: 1, contentsReviewed: true, questions: [expect.objectContaining({ id: 'question-id', sourceNumber: '101', typeId: type.id })] }))
    expect(wrapper.emitted('saved')).toHaveLength(1)
  }, 15000)
  it('다른 학원으로 전환한 뒤 도착한 예전 분석 결과를 표시하지 않는다', async () => {
    let resolve!: (value: unknown) => void
    const pending = new Promise(resolvePending => { resolve = resolvePending })
    vi.mocked(homeworkPdfAPI.upload).mockResolvedValue({ data: { ...result, state: 'PROCESSING', questions: [] } } as never)
    vi.mocked(homeworkPdfAPI.get).mockReturnValue(pending as never)
    const wrapper = await open(); await chooseAndAnalyze(wrapper)
    await wrapper.setProps({ academyId: 2, classes: [{ id: 20, name: '다른 가상 반', academyId: 2 }] }); await flushPromises()
    resolve({ data: { ...result, questions: [{ ...result.questions[0]!, text: '이전 학원 문항' }] } }); await flushPromises()
    expect(wrapper.text()).not.toContain('이전 학원 문항')
    expect(wrapper.findAll('article')).toHaveLength(0)
  }, 15000)
  it('전송 응답을 못 받은 경우 같은 요청 키로 재시도해 중복 분석을 막는다', async () => {
    vi.mocked(homeworkPdfAPI.upload).mockRejectedValueOnce(new Error('network'))
    const wrapper = await open(); await chooseAndAnalyze(wrapper)
    await button(wrapper, '유형 자동 분류').trigger('click'); await flushPromises()
    const calls = vi.mocked(homeworkPdfAPI.upload).mock.calls
    expect(calls).toHaveLength(2)
    expect(calls[0]![3]).toBe(calls[1]![3])
  }, 15000)
  it('분류 실패를 다른 유형으로 채우지 않고 미분류로 보존한다', async () => {
    vi.mocked(homeworkPdfAPI.upload).mockResolvedValue({ data: { ...result, questions: [{ ...result.questions[0]!, suggestedTypeId: null }] } } as never)
    const wrapper = await open(); await chooseAndAnalyze(wrapper)
    expect(wrapper.text()).toContain('미분류 1문항')
    wrapper.findAllComponents(ElCheckbox).at(-1)!.vm.$emit('update:modelValue', true)
    await flushPromises()
    vi.mocked(homeworkPdfAPI.register).mockResolvedValue({ data: { ...result, state: 'REGISTERED', homeworkId: 201 } } as never)
    await button(wrapper, '문항 숙제 등록').trigger('click'); await flushPromises()
    expect(vi.mocked(homeworkPdfAPI.register).mock.calls[0]![1].questions[0]!.typeId).toBeNull()
  }, 15000)
})

it('공용 한도가 소진되면 분석을 막고 이유를 안내한다', async () => {
  vi.mocked(homeworkPdfAPI.config).mockResolvedValueOnce({ data: { ...configuration,
    quota: { remaining: 0, dailyLimit: 8, limitedBySite: true } } } as never)
  const wrapper = await open()
  expect(wrapper.text()).toContain('0 / 8건')
  expect(wrapper.text()).toContain('사이트 전체 한도')
  await chooseAndAnalyze(wrapper)
  expect(homeworkPdfAPI.upload).not.toHaveBeenCalled()
})

it('분석 시작 후 서버에서 남은 횟수를 다시 조회한다', async () => {
  const config = vi.mocked(homeworkPdfAPI.config)
  for (const remaining of [5, 4]) {
    config.mockResolvedValueOnce({ data: { ...configuration,
      quota: { remaining, dailyLimit: 8, limitedBySite: false } } } as never)
  }
  const wrapper = await open()
  expect(wrapper.text()).toContain('5 / 8건')
  await chooseAndAnalyze(wrapper)
  expect(wrapper.text()).toContain('4 / 8건')
})
