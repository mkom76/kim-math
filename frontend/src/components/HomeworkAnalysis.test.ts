import { mount } from '@vue/test-utils'
import { expect, it } from 'vitest'
import HomeworkAnalysis from './HomeworkAnalysis.vue'

const analysis = {
  correct: 7, attempted: 9, incomplete: false, unmatched: [], unclassified: ['8'],
  types: [{ type: '합성함수', numbers: ['4'], attempted: 4, correct: 3 }],
}
const homework = { homeworkId: 1, homeworkTitle: '워크북', questionCount: 10, completion: 70,
  incorrectCount: 2, unsolvedCount: 1, unsolvedQuestions: '9', analysis }

it('완성도와 미풀이를 제외한 정답률을 구분한다', () => {
  const wrapper = mount(HomeworkAnalysis, { props: { homework } })
  for (const text of ['70%', '77.8%', '75%', '합성함수', '4번', '유형 미확정 오답 · 8번', '미풀이 · 9번'])
    expect(wrapper.text()).toContain(text)
})

it('번호 불일치 시 정답률 대신 확인 안내를 표시한다', () => {
  const incomplete = { ...analysis, attempted: null, correct: null, incomplete: true, types: [], unmatched: ['99'] }
  const wrapper = mount(HomeworkAnalysis, { props: { homework: { ...homework, analysis: incomplete } } })
  expect(wrapper.text()).toContain('확인할 번호 99')
  expect(wrapper.text()).not.toContain('77.8%')
})
