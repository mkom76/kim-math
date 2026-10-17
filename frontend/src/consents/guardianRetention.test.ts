import { describe, expect, it } from 'vitest'
import { GUARDIAN_SIGNUP_CONSENT } from './guardianSignupV1'

const rows = GUARDIAN_SIGNUP_CONSENT.sections.flatMap(section => section.rows)

describe('guardian retention consent before first issuance', () => {
  it('keeps the unused guardian-v1 version and defines a separate three-year inactivity clock', () => {
    expect(GUARDIAN_SIGNUP_CONSENT.version).toBe('guardian-v1')
    expect(rows.find(row => row.label === '이용 목적')?.value).toContain('학생 재연결 시 계정 재사용')
    expect(rows.find(row => row.label === '보유 기간')?.value).toBe(
      '학생 연결 또는 보호자 서비스 이용 기간. 활성 학생 연결이 모두 해제되고 보호자 서비스 이용도 없는 경우, 마지막 학생 연결 해제일과 마지막 보호자 서비스 이용일 중 늦은 날부터 3년',
    )
  })

  it('ends access immediately on unlink without implying account withdrawal or extending student retention', () => {
    expect(rows.find(row => row.label === '연결 해제')?.value).toContain('학생 연결 해제는 보호자 회원 탈퇴가 아닙니다.')
    expect(rows.find(row => row.label === '연결 해제')?.value).toContain('열람 권한은 즉시 종료')
    expect(rows.find(row => row.label === '보유 범위')?.value).toContain('학생 정보의 보유 기간을 연장하거나')
    expect(rows.map(row => row.value).join(' ')).not.toContain('삭제 요청이나 연결 해제 시 지체 없이 삭제')
  })

  it('does not delay a verified deletion request until the three-year deadline', () => {
    const deletion = rows.find(row => row.label === '탈퇴·삭제')?.value
    expect(deletion).toContain('본인 확인 후 지체 없이 처리')
    expect(deletion).toContain('법령상 보존 의무가 있는 정보만')
    expect(deletion).toContain('3년 보유 기간을 이유로 삭제 요청을 일괄 거절하지 않습니다.')
  })
})
