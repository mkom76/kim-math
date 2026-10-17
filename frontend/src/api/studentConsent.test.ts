import { beforeEach, describe, expect, it, vi } from 'vitest'

const { http, interceptors } = vi.hoisted(() => ({
  http: { get: vi.fn(), post: vi.fn() },
  interceptors: { reject: undefined as ((error: unknown) => Promise<unknown>) | undefined },
}))
vi.mock('axios', async importOriginal => {
  const actual = await importOriginal<typeof import('axios')>()
  return {
    ...actual,
    default: {
      ...actual.default,
      create: () => ({
        ...http,
        interceptors: {
          request: { use: vi.fn() },
          response: { use: (_: unknown, reject: (error: unknown) => Promise<unknown>) => { interceptors.reject = reject } },
        },
      }),
    },
  }
})
import { authAPI } from './client'

describe('student consent API and policy errors', () => {
  beforeEach(() => { http.get.mockReset(); http.post.mockReset() })

  it('loads policy status and sends both explicit confirmations without a student id', () => {
    authAPI.getStudentConsentStatus()
    expect(http.get).toHaveBeenCalledExactlyOnceWith('/auth/student-consent')
    const body = { consentVersion: 'student-v2', minimumAgeConfirmed: true, privacyConsent: true }
    authAPI.agreeStudentConsent(body)
    expect(http.post).toHaveBeenCalledExactlyOnceWith('/auth/student-consent/agree', body)
  })

  it('notifies the shell once and does not retry a consent-required POST as a CSRF failure', async () => {
    const listener = vi.fn()
    window.addEventListener('student-consent-required', listener)
    const error = { response: { status: 403, data: { code: 'STUDENT_CONSENT_REQUIRED' } }, config: { method: 'post' } }
    try {
      await expect(interceptors.reject!(error)).rejects.toBe(error)
      expect(listener).toHaveBeenCalledOnce()
      expect(http.post).not.toHaveBeenCalled()
      expect(error.config).not.toHaveProperty('_csrfRetry')
    } finally {
      window.removeEventListener('student-consent-required', listener)
    }
  })

  it('does not open the consent gate for unrelated failures', async () => {
    const listener = vi.fn()
    window.addEventListener('student-consent-required', listener)
    const error = { response: { status: 403, data: { message: '접근 권한이 없습니다.' } }, config: { method: 'get' } }
    try {
      await expect(interceptors.reject!(error)).rejects.toBe(error)
      expect(listener).not.toHaveBeenCalled()
    } finally {
      window.removeEventListener('student-consent-required', listener)
    }
  })
})
