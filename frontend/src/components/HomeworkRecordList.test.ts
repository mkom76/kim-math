import { mount } from '@vue/test-utils'
import { describe, expect, it } from 'vitest'
import HomeworkRecordList from './HomeworkRecordList.vue'

describe('homework record list', () => {
  it('shows the latest three first and keeps all older records in closed details without changing the input', () => {
    const records = [1, 5, 2, 4, 3].map((id) => ({
      id,
      homeworkTitle: `숙제 ${id}`,
      lessonDate: `2026-11-0${id}`,
    }))
    const wrapper = mount(HomeworkRecordList, { props: { records } })
    expect(
      wrapper
        .findAll('.homework-records > .homework-records__list .homework-records__info > strong')
        .map((row) => row.text()),
    ).toEqual(['숙제 5', '숙제 4', '숙제 3'])
    expect(
      wrapper.findAll('details .homework-records__info > strong').map((row) => row.text()),
    ).toEqual(['숙제 2', '숙제 1'])
    expect((wrapper.get('details').element as HTMLDetailsElement).open).toBe(false)
    expect(records.map((record) => record.id)).toEqual([1, 5, 2, 4, 3])
  })
  it('distinguishes zero completion and errors from unentered values and keeps the due date', () => {
    const wrapper = mount(HomeworkRecordList, {
      props: {
        records: [
          {
            id: 1,
            homeworkTitle: '영점 기록',
            completion: 0,
            incorrectCount: 0,
            dueDate: '2026-11-20',
          },
          { id: 2, homeworkTitle: '미입력 기록' },
        ],
      },
    })
    const rows = wrapper.findAll('.homework-records__row')
    expect(rows.find((row) => row.text().includes('영점 기록'))?.text()).toContain('0%')
    expect(rows.find((row) => row.text().includes('영점 기록'))?.text()).toContain('오답 0개')
    expect(rows.find((row) => row.text().includes('영점 기록'))?.text()).toContain(
      '기한 2026.11.20',
    )
    expect(rows.find((row) => row.text().includes('미입력 기록'))?.text()).toContain('오답 미입력')
    expect(wrapper.find('details').exists()).toBe(false)
  })
  it('provides an empty state without a misleading completed-homework message', () => {
    const wrapper = mount(HomeworkRecordList, { props: { records: [] } })
    expect(wrapper.text()).toContain('등록된 숙제가 없습니다.')
    expect(wrapper.find('details').exists()).toBe(false)
  })
})
