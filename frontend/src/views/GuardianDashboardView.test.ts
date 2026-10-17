import { flushPromises, mount } from '@vue/test-utils'
import { beforeEach, describe, expect, it, vi } from 'vitest'

import type { GuardianStudentOverview } from '@/api/client'
import GuardianDashboardView from './GuardianDashboardView.vue'

const { getStudents, getStudentOverview, unlinkStudent, errorMessage, confirm, logout } = vi.hoisted(
  () => ({
    getStudents: vi.fn(),
    getStudentOverview: vi.fn(),
    unlinkStudent: vi.fn(),
    errorMessage: vi.fn(),
    confirm: vi.fn(),
    logout: vi.fn(),
  }),
)

vi.mock('@/api/client', () => ({ guardianAPI: { getStudents, getStudentOverview, unlinkStudent } }))
vi.mock('@/stores/auth', () => ({ useAuthStore: () => ({ logout }) }))
vi.mock('vue-router', () => ({ useRouter: () => ({ replace: vi.fn() }) }))
vi.mock('element-plus', () => ({ ElMessage: { error: errorMessage }, ElMessageBox: { confirm } }))

const student = { id: 4, name: '학생1', grade: '고1', school: '학교1', academyName: '학원' }

function overview(classId = 20, title = '기본반 숙제'): GuardianStudentOverview {
  return {
    student,
    classes: [
      { classId: 20, className: '기본반', status: 'ACTIVE' },
      { classId: 17, className: '이전반', status: 'COMPLETED' },
    ],
    selectedClassId: classId,
    lessons: [],
    homeworks: [{ title, completion: 80 }],
    tests: [],
  }
}

function mountView() {
  return mount(GuardianDashboardView, {
    global: {
      directives: { loading: {} },
      stubs: {
        ElButton: { template: '<button><slot /></button>' },
        ElCard: { template: '<div><slot /></div>' },
        ElEmpty: { props: ['description'], template: '<div>{{ description }}</div>' },
        ElTag: { template: '<span><slot /></span>' },
        RouterLink: { props: ['to'], template: '<a :href="to"><slot /></a>' },
      },
    },
  })
}

describe('GuardianDashboardView', () => {
  beforeEach(() => {
    getStudents.mockReset().mockResolvedValue({ data: [student] })
    getStudentOverview.mockReset().mockResolvedValue({ data: overview() })
    unlinkStudent.mockReset().mockResolvedValue(undefined)
    errorMessage.mockReset()
    confirm.mockReset().mockResolvedValue(undefined)
    logout.mockReset()
  })

  it('shows compact class choices including completed history', async () => {
    const wrapper = mountView()
    await flushPromises()

    expect(getStudentOverview).toHaveBeenCalledWith(4, undefined)
    expect(wrapper.findAll('option').map((option) => option.text())).toEqual([
      '기본반',
      '이전반 · 종강',
    ])
    expect((wrapper.get('select').element as HTMLSelectElement).value).toBe('20')
    expect(wrapper.text()).toContain('기본반 숙제')
  })

  it('clears the previous class data immediately and loads completed-class records', async () => {
    const wrapper = mountView()
    await flushPromises()
    let resolveRequest!: (response: { data: GuardianStudentOverview }) => void
    getStudentOverview.mockImplementationOnce(
      () =>
        new Promise((resolve) => {
          resolveRequest = resolve
        }),
    )

    await wrapper.get('select').setValue('17')

    expect(getStudentOverview).toHaveBeenLastCalledWith(4, 17)
    expect(wrapper.text()).not.toContain('기본반 숙제')
    expect(wrapper.text()).toContain('학습 정보를 불러오는 중')

    resolveRequest({ data: overview(17, '이전반 숙제') })
    await flushPromises()

    expect(wrapper.text()).toContain('이전반 숙제')
    expect(wrapper.text()).toContain('종강 · 조회 전용')
    expect(wrapper.text()).not.toContain('기본반 숙제')
  })

  it('does not retain previous records when selecting a class fails and allows retry', async () => {
    const wrapper = mountView()
    await flushPromises()
    getStudentOverview.mockRejectedValueOnce(new Error('forbidden'))

    await wrapper.get('select').setValue('17')
    await flushPromises()

    expect(wrapper.text()).not.toContain('기본반 숙제')
    expect(wrapper.text()).toContain('학습 정보를 불러오지 못했습니다.')
    expect(errorMessage).toHaveBeenCalledOnce()
    expect(wrapper.find('select').exists()).toBe(true)

    getStudentOverview.mockResolvedValueOnce({ data: overview(17, '이전반 숙제') })
    const retry = wrapper.findAll('button').find((button) => button.text() === '다시 시도')
    await retry!.trigger('click')
    await flushPromises()

    expect(getStudentOverview).toHaveBeenLastCalledWith(4, 17)
    expect(wrapper.text()).toContain('이전반 숙제')
  })

  it('ignores a delayed response for a class that is no longer selected', async () => {
    const wrapper = mountView()
    await flushPromises()
    let resolvePrevious!: (response: { data: GuardianStudentOverview }) => void
    getStudentOverview.mockImplementationOnce(
      () =>
        new Promise((resolve) => {
          resolvePrevious = resolve
        }),
    )

    await wrapper.get('select').setValue('17')
    getStudentOverview.mockResolvedValueOnce({ data: overview(20, '현재반 새 숙제') })
    await wrapper.get('select').setValue('20')
    await flushPromises()

    resolvePrevious({ data: overview(17, '지연된 이전반 숙제') })
    await flushPromises()

    expect(wrapper.text()).toContain('현재반 새 숙제')
    expect(wrapper.text()).not.toContain('지연된 이전반 숙제')
    expect((wrapper.get('select').element as HTMLSelectElement).value).toBe('20')
  })

  it('keeps student navigation but clears previous classes and records on failed student change', async () => {
    getStudents.mockResolvedValueOnce({ data: [student, { ...student, id: 5, name: '학생2' }] })
    const wrapper = mountView()
    await flushPromises()
    getStudentOverview.mockRejectedValueOnce(new Error('network'))

    await wrapper.findAll('.student-tabs button')[1]!.trigger('click')
    await flushPromises()

    expect(getStudentOverview).toHaveBeenLastCalledWith(5, undefined)
    expect(wrapper.get('.profile h2').text()).toBe('학생2')
    expect(wrapper.find('.student-tabs').exists()).toBe(true)
    expect(wrapper.find('select').exists()).toBe(false)
    expect(wrapper.text()).not.toContain('기본반 숙제')
  })

  it('renders a plain class label when only one class exists', async () => {
    getStudentOverview.mockResolvedValueOnce({
      data: { ...overview(), classes: overview().classes.slice(0, 1) },
    })
    const wrapper = mountView()
    await flushPromises()

    expect(wrapper.find('select').exists()).toBe(false)
    expect(wrapper.get('.class-context').text()).toContain('기본반')
  })

  it('explains account retention when no student is linked and links to the public policy', async () => {
    getStudents.mockResolvedValueOnce({ data: [] })
    const wrapper = mountView()
    await flushPromises()

    expect(wrapper.text()).toContain('연결된 학생이 없습니다.')
    expect(wrapper.text()).toContain('보호자 계정은 유지됩니다.')
    expect(wrapper.text()).toContain('새 초대를 받아 확인해 주세요.')
    expect(wrapper.get('a').attributes('href')).toBe('/privacy')
    expect(getStudentOverview).not.toHaveBeenCalled()
    expect(logout).not.toHaveBeenCalled()
  })

  it('clears access to the last student after unlink without deleting or logging out the account', async () => {
    const wrapper = mountView()
    await flushPromises()
    const unlinkButton = wrapper.findAll('button').find(button => button.text() === '연결 해제')!
    await unlinkButton.trigger('click')
    await flushPromises()

    expect(confirm).toHaveBeenCalledWith(
      expect.stringContaining('학생 연결 해제는 보호자 회원 탈퇴가 아닙니다.'),
      '학생 연결 해제', expect.objectContaining({ type: 'warning' }),
    )
    expect(unlinkStudent).toHaveBeenCalledExactlyOnceWith(4)
    expect(wrapper.text()).toContain('보호자 계정은 유지됩니다.')
    expect(wrapper.text()).not.toContain('기본반 숙제')
    expect(wrapper.find('.profile').exists()).toBe(false)
    expect(logout).not.toHaveBeenCalled()
  })

  it('preserves the student and account when unlink is cancelled or fails', async () => {
    const wrapper = mountView()
    await flushPromises()
    const unlinkButton = wrapper.findAll('button').find(button => button.text() === '연결 해제')!
    confirm.mockRejectedValueOnce('cancel')
    await unlinkButton.trigger('click')
    await flushPromises()
    expect(unlinkStudent).not.toHaveBeenCalled()
    expect(wrapper.text()).toContain('기본반 숙제')

    unlinkStudent.mockRejectedValueOnce(new Error('network'))
    await unlinkButton.trigger('click')
    await flushPromises()
    expect(errorMessage).toHaveBeenCalledWith('학생 연결을 해제하지 못했습니다.')
    expect(wrapper.text()).toContain('기본반 숙제')
    expect(logout).not.toHaveBeenCalled()
  })
})
