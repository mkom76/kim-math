import { mount } from '@vue/test-utils'
import { describe, expect, it } from 'vitest'
import ExamScoreTrend from './ExamScoreTrend.vue'

describe('exam score graph', () => {
  it('keeps zero scores, omits hidden values, and breaks the line across missing scores', () => {
    const wrapper = mount(ExamScoreTrend, {
      props: {
        submissions: [
          { id: 3, testTitle: '마지막', totalScore: 100, submittedAt: '2026-11-03' },
          { id: 1, testTitle: '처음', totalScore: 0, submittedAt: '2026-11-01' },
          {
            id: 2,
            testTitle: '비공개',
            totalScore: null as unknown as number,
            submittedAt: '2026-11-02',
          },
        ],
      },
    })
    expect(wrapper.findAll('circle title').map((point) => point.text())).toEqual([
      '처음 · 내 점수 0점',
      '마지막 · 내 점수 100점',
    ])
    expect(wrapper.find('polyline').exists()).toBe(false)
    wrapper.unmount()
  })
  it('does not plot missing averages as zero', () => {
    const wrapper = mount(ExamScoreTrend, {
      props: { submissions: [{ id: 1, testTitle: '시험', totalScore: 50 }] },
    })
    expect(wrapper.findAll('circle')).toHaveLength(1)
    expect(wrapper.text()).not.toContain('반 평균')
    wrapper.unmount()
  })
})
