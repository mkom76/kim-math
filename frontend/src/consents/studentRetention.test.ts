import { describe, expect, it } from 'vitest'
import { STUDENT_SIGNUP_CONSENT } from './studentSignupV2'
import { CONSENT_V2 } from './v2'

describe('student retention consent', () => {
  it.each([STUDENT_SIGNUP_CONSENT, CONSENT_V2])('uses three years after final withdrawal in $version', (document) => {
    const retentionRows = document.sections.flatMap((section) => section.rows)
      .filter((row) => row.label === '보유 기간')

    expect(retentionRows.length).toBeGreaterThan(0)
    for (const row of retentionRows) {
      expect(row.value).toBe('재원 기간 및 최종 퇴원 후 3년')
    }
    const text = document.sections.flatMap((section) => section.rows.map((row) => row.value)).join(' ')
    expect(text).toContain('개별 반의 종강이나 다른 반으로의 이동은 최종 퇴원이 아닙니다.')
    expect(text).toContain('회원 탈퇴, 동의 철회 또는 삭제 요청')
    expect(text).toContain('3년 보유 기간을 이유로 삭제 요청을 일괄 거절하지 않습니다.')
    expect(text).not.toMatch(/회계|정산|결제|5년/)
  })
})
