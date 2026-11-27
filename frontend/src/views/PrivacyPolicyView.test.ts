import { mount } from '@vue/test-utils'
import { describe, expect, it, vi } from 'vitest'
import PrivacyPolicyView from './PrivacyPolicyView.vue'

vi.mock('vue-router', () => ({ useRouter: () => ({ back: vi.fn() }) }))

describe('PrivacyPolicyView retention policy', () => {
  it('distinguishes final withdrawal, early deletion requests and temporary authentication data', () => {
    const wrapper = mount(PrivacyPolicyView, {
      global: { stubs: { ElButton: { template: '<button><slot /></button>' } } },
    })

    expect(wrapper.text()).toContain('재원 기간 및 최종 퇴원 후 3년')
    expect(wrapper.text()).toContain('개별 반의 종강이나 다른 반으로의 이동은 최종 퇴원이 아닙니다.')
    expect(wrapper.text()).toContain('3년 보유 기간을 이유로 삭제 요청을 일괄 거절하지 않습니다.')
    expect(wrapper.text()).toContain('각 유효기간과 로그아웃·철회 기준')
    expect(wrapper.text()).toContain('동의 증빙도 삭제 검토 대상')
    expect(wrapper.text()).toContain('현재 서비스에는 결제·정산')
  })

  it('separates guardian accounts, immediate access revocation and a three-year no-link/no-use deadline', () => {
    const wrapper = mount(PrivacyPolicyView, {
      global: { stubs: { ElButton: { template: '<button><slot /></button>' } } },
    })

    expect(wrapper.text()).toContain('활성 학생 연결이 모두 해제되고 보호자 서비스 이용도 없는 경우')
    expect(wrapper.text()).toContain('마지막 학생 연결 해제일과 마지막 보호자 서비스 이용일 중 늦은 날부터 3년')
    expect(wrapper.text()).toContain('학생 연결 해제는 보호자 회원 탈퇴가 아닙니다.')
    expect(wrapper.text()).toContain('해당 학생의 열람 권한은 즉시 종료')
    expect(wrapper.text()).toContain('보호자 회원 탈퇴, 동의 철회 또는 삭제 요청')
    expect(wrapper.text()).toContain('학생 정보의 보유 기간을 연장하거나')
    expect(wrapper.text()).not.toContain('계정 유지에 필요한 기간 동안')
  })

  it('keeps photo Q&A retention and external transfer notices alongside Kakao account disclosures', () => {
    const wrapper = mount(PrivacyPolicyView, {
      global: { stubs: { ElButton: { template: '<button><slot /></button>' } } },
    })

    expect(wrapper.text()).toContain('카카오 서비스 사용자 식별자')
    expect(wrapper.text()).toContain('보호자 연결 정보')
    expect(wrapper.text()).toContain('최대 약 10분 임시 보관')
    expect(wrapper.text()).toContain('계정별 일별 횟수는 최대 35일')
    expect(wrapper.text()).toContain('사진을 선택하는 것만으로는 전송하지 않습니다.')
    expect(wrapper.text()).toContain('만 15세 이상')
    expect(wrapper.text()).not.toContain('앱 안에서는 사용자가 직접 계정을 만들지 않습니다.')
  })
})
