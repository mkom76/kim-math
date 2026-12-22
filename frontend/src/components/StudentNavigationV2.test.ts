import { mount } from '@vue/test-utils'
import { beforeEach, describe, expect, it, vi } from 'vitest'

import StudentBottomNavV2 from './StudentBottomNavV2.vue'
import StudentMoreView from '@/views/student-v2/StudentMoreView.vue'

const { push, routeState } = vi.hoisted(() => ({
  push: vi.fn(),
  routeState: { path: '/student/dashboard' },
}))

vi.mock('vue-router', () => ({
  useRoute: () => routeState,
  useRouter: () => ({ push }),
}))

const iconStub = { template: '<span><slot/></span>' }

describe('student V2 navigation', () => {
  beforeEach(() => {
    push.mockReset()
    routeState.path = '/student/dashboard'
  })

  it('navigates directly to home, exam statistics and homework statistics', async () => {
    const wrapper = mount(StudentBottomNavV2, {
      global: { stubs: { ElIcon: iconStub } },
    })

    expect(wrapper.findAll('.tab').map((tab) => tab.text())).toEqual(['홈', '시험통계', '숙제통계', '더보기'])
    await wrapper.findAll('.tab')[1]!.trigger('click')
    expect(push).toHaveBeenLastCalledWith('/student/statistics/tests')
    await wrapper.findAll('.tab')[2]!.trigger('click')
    expect(push).toHaveBeenLastCalledWith('/student/statistics/homework')
    await wrapper.findAll('.tab')[3]!.trigger('click')
    expect(push).toHaveBeenLastCalledWith('/student/more')
    wrapper.unmount()
  })

  it.each([
    ['/student/dashboard', '홈'],
    ['/student/statistics/tests', '시험통계'],
    ['/student/tests/1/result', '시험통계'],
    ['/student/statistics/homework', '숙제통계'],
    ['/student/more', '더보기'],
    ['/student/clinic', '더보기'],
  ])('marks the destination for %s', (path, label) => {
    routeState.path = path
    const wrapper = mount(StudentBottomNavV2, { global: { stubs: { ElIcon: iconStub } } })
    expect(wrapper.get('[aria-current="page"]').text()).toBe(label)
    wrapper.unmount()
  })

  it('shows four statistics destinations as full menu rows', async () => {
    const wrapper = mount(StudentMoreView, {
      global: { stubs: { ElIcon: iconStub } },
    })

    const statisticsSection = wrapper.find('[aria-labelledby="more-statistics-title"]')
    const rows = statisticsSection.findAll('.more-menu-row')
    expect(rows.map((row) => row.find('strong').text())).toEqual([
      '시험 통계',
      '숙제 통계',
      '출석 통계',
      '영상시청현황',
    ])

    const attendanceRow = rows[2]
    if (!attendanceRow) throw new Error('출석 통계 메뉴를 찾을 수 없습니다')
    await attendanceRow.trigger('pointerdown')
    expect(push).not.toHaveBeenCalled()

    await attendanceRow.trigger('pointerup')
    expect(push).not.toHaveBeenCalled()

    await attendanceRow.trigger('click')
    expect(push).toHaveBeenCalledWith('/student/statistics/attendance')
  })

  it('hides unused exam taking while keeping clinic and Q&A reachable', async () => {
    const wrapper = mount(StudentMoreView, { global: { stubs: { ElIcon: iconStub } } })
    const rows = wrapper.findAll('[aria-labelledby="more-service-title"] .more-menu-row')
    expect(rows.map(row => row.find('strong').text())).not.toContain('시험 응시')
    expect(rows.slice(0, 2).map(row => row.find('strong').text())).toEqual(['클리닉 신청', 'Q&A'])
    for (const [index, path] of ['/student/clinic', '/student/solution-notebook'].entries()) {
      await rows[index]!.trigger('click')
      expect(push).toHaveBeenLastCalledWith(path)
    }
    wrapper.unmount()
  })
})
