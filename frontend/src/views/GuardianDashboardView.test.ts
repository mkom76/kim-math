import { flushPromises, mount } from '@vue/test-utils'
import { beforeEach, describe, expect, it, vi } from 'vitest'

import type { GuardianStudentOverview } from '@/api/client'
import GuardianDashboardView from './GuardianDashboardView.vue'

const { getStudents, getStudentOverview, unlinkStudent, getStatus, recordActivity, clearLocalSession, replace, errorMessage, confirm, logout } = vi.hoisted(
  () => ({
    getStudents: vi.fn(),
    getStudentOverview: vi.fn(),
    unlinkStudent: vi.fn(),
    getStatus: vi.fn(), recordActivity: vi.fn(), clearLocalSession: vi.fn(), replace: vi.fn(),
    errorMessage: vi.fn(),
    confirm: vi.fn(),
    logout: vi.fn(),
  }),
)

vi.mock('@/api/client', () => ({ guardianAPI: { getStudents, getStudentOverview, unlinkStudent }, guardianAccountAPI: { getStatus, recordActivity } }))
vi.mock('@/stores/auth', () => ({ useAuthStore: () => ({ logout, clearLocalSession }) }))
vi.mock('vue-router', () => ({ useRouter: () => ({ replace }) }))
vi.mock('element-plus', () => ({ ElMessage: { error: errorMessage }, ElMessageBox: { confirm } }))

const student = { id: 4, name: '학생1', grade: '고1', school: '학교1', academyName: '학원' }
const account = { accountId: 12, lifecycleId: 8, activeLinkCount: 1, lastUsedAt: '2026-10-19T10:00:00', lastUnlinkedAt: null, retentionStartedAt: null, purgeAfter: null }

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
        GuardianPrivacyDialog: { props: ['visible', 'account'], emits: ['completed'], template: '<button v-if="visible" data-test="finish-withdrawal" @click="$emit(\'completed\', {})">완료</button>' },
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
    getStatus.mockReset().mockResolvedValue({ data: account })
    recordActivity.mockReset().mockResolvedValue({ data: account })
    clearLocalSession.mockReset().mockResolvedValue(undefined)
    replace.mockReset()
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

  it('reads retention status without counting mounted reads as guardian use', async () => {
    const wrapper = mountView()
    await flushPromises()
    expect(getStatus).toHaveBeenCalledOnce()
    expect(recordActivity).not.toHaveBeenCalled()
    expect(wrapper.text()).toContain('학생 연결 1건이 있어 계정을 유지합니다.')
    await wrapper.get('[data-test="guardian-continue"]').trigger('click')
    await flushPromises()
    expect(recordActivity).toHaveBeenCalledOnce()
  })

  it('records only explicit student or class selection and refreshes status after unlink', async () => {
    const wrapper = mountView()
    await flushPromises()
    await wrapper.find('.student-tabs button').trigger('click')
    await flushPromises()
    await wrapper.get('select').setValue('17')
    await flushPromises()
    expect(recordActivity).toHaveBeenCalledTimes(2)
    await wrapper.findAll('button').find(button => button.text() === '연결 해제')!.trigger('click')
    await flushPromises()
    expect(getStatus).toHaveBeenCalledTimes(2)
    expect(recordActivity).toHaveBeenCalledTimes(2)
  })

  it('shows the unlinked retention date and permits status and activity failures to be retried', async () => {
    getStudents.mockResolvedValue({ data: [] })
    getStatus.mockRejectedValueOnce(new Error('network'))
    const wrapper = mountView()
    await flushPromises()
    expect(wrapper.text()).toContain('계정 보유 상태를 불러오지 못했습니다.')
    getStatus.mockResolvedValueOnce({ data: { ...account, activeLinkCount: 0, purgeAfter: '2029-10-19T10:00:00' } })
    await wrapper.get('[data-test="guardian-status-retry"]').trigger('click')
    await flushPromises()
    expect(wrapper.text()).toContain('보유기간 만료 대상입니다.')
    recordActivity.mockRejectedValueOnce(new Error('network'))
    await wrapper.get('[data-test="guardian-continue"]').trigger('click')
    await flushPromises()
    expect(wrapper.text()).toContain('이용 기록을 저장하지 못했습니다.')
    await wrapper.get('[data-test="guardian-continue"]').trigger('click')
    await flushPromises()
    expect(recordActivity).toHaveBeenCalledTimes(2)
  })

  it('logs out after successful guardian withdrawal and clears local state if the server session is already gone', async () => {
    const wrapper = mountView()
    await flushPromises()
    logout.mockRejectedValueOnce(new Error('session already invalidated'))
    await wrapper.get('[data-test="guardian-withdraw"]').trigger('click')
    await wrapper.get('[data-test="finish-withdrawal"]').trigger('click')
    await flushPromises()
    expect(logout).toHaveBeenCalledOnce()
    expect(clearLocalSession).toHaveBeenCalledOnce()
    expect(replace).toHaveBeenCalledWith('/login')
  })

  it('does not replace new activity state with a delayed initial status read', async () => {
    let resolveStatus!: (value: { data: typeof account }) => void
    getStatus.mockReturnValueOnce(new Promise(resolve => { resolveStatus = resolve }))
    const wrapper = mountView()
    await flushPromises()
    recordActivity.mockResolvedValueOnce({ data: { ...account, activeLinkCount: 0, purgeAfter: '2029-10-19T10:00:00' } })
    await wrapper.find('.student-tabs button').trigger('click')
    await flushPromises()
    resolveStatus({ data: account })
    await flushPromises()
    expect(wrapper.text()).toContain('보유기간 만료 대상입니다.')
    expect(wrapper.text()).not.toContain('학생 연결 1건이 있어 계정을 유지합니다.')
  })
})
