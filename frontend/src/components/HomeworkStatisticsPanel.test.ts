import { mount } from '@vue/test-utils'
import { it, expect } from 'vitest'
import Panel from './HomeworkStatisticsPanel.vue'

const rows = Array.from({ length: 6 }, (_, i) => ({
  id: i,
  homeworkTitle: '숙제 ' + i,
  unitRound: {
    subject: i === 0 ? '대수' : '공통수학2',
    date: '2026-11-0' + (i + 1),
    parts: [
      {
        unit: '함수',
        middle: '역함수',
        type: '역함수 구하기',
        attempted: 5,
        skipped: 1,
        wrong: [String(i + 1)],
      },
    ],
  },
}))
it('filters before slicing, uses distinct denominators, opens exact numbers and resets by subject', async () => {
  const w = mount(Panel, { props: { records: rows } })
  expect(w.text()).toContain('67%')
  expect(w.text()).toContain('80%')
  expect(w.text()).toContain('4회 오답')
  await w.get('.insight button').trigger('click')
  expect(w.get('.leaf').text()).toContain('숙제 5 · 오답 6번')
  expect(w.get('.leaf').text()).not.toContain('숙제 1')
  await w.findAll('.report__scope button')[2]!.trigger('click')
  expect(w.text()).toContain('5회 오답')
  await w.get('select').setValue('대수')
  expect(w.text()).toContain('표본 적음')
  expect(w.text()).not.toContain('다시 살펴볼 유형')
  await w.findAll('.report__tabs button')[1]!.trigger('click')
  expect(w.text()).toContain('숙제 0')
  expect(w.text()).not.toContain('숙제 5')
})
it('does not invent a topic or a percentage for skipped items', () => {
  const w = mount(Panel, {
    props: {
      records: [
        {
          unitRound: {
            subject: '대수',
            parts: [{ unit: '', middle: '', type: '', attempted: 0, skipped: 3, wrong: [] }],
          },
        },
      ],
    },
  })
  expect(w.text()).toContain('미분류')
  expect(w.text()).toContain('—')
  expect(w.text()).not.toMatch(/NaN|AI|다시 살펴볼 유형/)
  expect(mount(Panel, { props: { records: [{}] } }).text()).toBe('')
})
