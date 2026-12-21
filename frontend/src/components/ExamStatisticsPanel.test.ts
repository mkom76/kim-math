import { mount } from '@vue/test-utils'
import { describe, expect, it } from 'vitest'
import type { Submission } from '@/api/client'
import ErrorCauseTrends from './ErrorCauseTrends.vue'
import ExamStatisticsPanel from './ExamStatisticsPanel.vue'

const records: Submission[] = [
  {
    id: 1,
    testId: 1,
    classId: 1,
    testTitle: '첫 시험',
    totalScore: 0,
    submittedAt: '2026-11-01',
    lessonDate: '2026-11-01',
  },
  {
    id: 2,
    testId: 2,
    classId: 1,
    testTitle: '둘째 시험',
    totalScore: 80,
    submittedAt: '2026-11-02',
    lessonDate: '2026-11-02',
  },
  {
    id: 3,
    testId: 3,
    classId: 1,
    testTitle: '셋째 시험',
    totalScore: 90,
    submittedAt: '2026-11-03',
    lessonDate: '2026-11-03',
  },
]
function mountPanel() {
  return mount(ExamStatisticsPanel, {
    props: { submissions: records },
    slots: { 'score-records': '<p data-test="score-history">점수 상세 목록</p>' },
  })
}
describe('exam statistics panels', () => {
  it('starts with score trends and keeps both long histories collapsed', async () => {
    const wrapper = mountPanel()
    expect(wrapper.get('[role="tab"][aria-selected="true"]').text()).toBe('점수 변화')
    expect(
      wrapper.findAll('details').every((detail) => !(detail.element as HTMLDetailsElement).open),
    ).toBe(true)
    expect(wrapper.find('[data-test="score-history"]').exists()).toBe(false)
    await wrapper.get('[role="tab"]:first-child').trigger('click')
    const detail = wrapper.get('.exam-report__details')
    ;(detail.element as HTMLDetailsElement).open = true
    await detail.trigger('toggle')
    expect(wrapper.find('[data-test="score-history"]').exists()).toBe(true)
    wrapper.unmount()
  })
  it('applies selected exams to the graph and history while keeping score and cause selections independent', async () => {
    const wrapper = mountPanel()
    await wrapper.get('[role="tab"]:last-child').trigger('click')
    await wrapper.findAll('.exam-report__scope button')[1]!.trigger('click')
    await wrapper.findAll('input[type="checkbox"]')[1]!.setValue(false)
    await wrapper.get('.exam-report__apply').trigger('click')
    expect(
      wrapper
        .findComponent(ErrorCauseTrends)
        .props('submissions')
        .map((record: Submission) => record.id),
    ).toEqual([1, 3])
    expect(wrapper.get('.exam-report__count').text()).toBe('선택한 2개 시험')
    await wrapper.get('[role="tab"]:first-child').trigger('click')
    expect(wrapper.get('.exam-report__count').text()).toBe('전체 3개 시험')
    expect(
      (wrapper.emitted('scoreSelection')!.at(-1)![0] as Submission[]).map((record) => record.id),
    ).toEqual([1, 2, 3])
    await wrapper.get('[role="tab"]:last-child').trigger('click')
    expect(wrapper.get('.exam-report__count').text()).toBe('선택한 2개 시험')
    wrapper.unmount()
  })
  it('cancels draft changes and prevents an empty selection', async () => {
    const wrapper = mountPanel()
    await wrapper.get('.exam-report__change').trigger('click')
    await wrapper.findAll('.exam-report__picker-tools button')[1]!.trigger('click')
    expect(wrapper.get('.exam-report__apply').attributes('disabled')).toBeDefined()
    await wrapper.findAll('.exam-report__actions button')[0]!.trigger('click')
    expect(wrapper.get('.exam-report__count').text()).toBe('전체 3개 시험')
    wrapper.unmount()
  })
  it('clears selections and expanded history when the parent changes classes', async () => {
    const wrapper = mountPanel()
    await wrapper.get('.exam-report__change').trigger('click')
    await wrapper.findAll('input[type="checkbox"]')[0]!.setValue(false)
    await wrapper.get('.exam-report__apply').trigger('click')
    const other = [{ ...records[0]!, classId: 2, id: 9, testId: 9, testTitle: '다른 반 시험' }]
    await wrapper.setProps({ submissions: other })
    expect(wrapper.get('.exam-report__count').text()).toBe('전체 1개 시험')
    expect(wrapper.findComponent(ErrorCauseTrends).props('submissions')).toEqual(other)
    expect(wrapper.find('.exam-report__picker').exists()).toBe(false)
    wrapper.unmount()
  })
  it('supports keyboard tab navigation', async () => {
    const wrapper = mountPanel()
    await wrapper.findAll('[role="tab"]')[1]!.trigger('keydown', { key: 'ArrowRight' })
    expect(wrapper.get('[role="tab"][aria-selected="true"]').text()).toBe('점수 변화')
    wrapper.unmount()
  })
})
