import { beforeEach, describe, expect, it, vi } from 'vitest'
const { http } = vi.hoisted(() => ({ http: { get: vi.fn(), post: vi.fn() } }))
vi.mock('axios', async importOriginal => {
  const actual = await importOriginal<typeof import('axios')>()
  return { ...actual, default: { ...actual.default, create: () => ({ ...http, interceptors: { request: { use: vi.fn() }, response: { use: vi.fn() } } }) } }
})
import { guardianAccountAPI, operatorGuardianPrivacyAPI, type GuardianPrivacyRequest } from './client'
const request: GuardianPrivacyRequest = { reason: 'USER_REQUEST', confirmationAccountId: 12, confirmationLifecycleId: 8, identityVerified: false, confirmed: true }
describe('guardian lifecycle API contracts', () => {
  beforeEach(() => { http.get.mockReset(); http.post.mockReset() })
  it('separates a non-mutating status read and explicit activity request', () => {
    guardianAccountAPI.getStatus()
    expect(http.get).toHaveBeenCalledExactlyOnceWith('/guardian/account')
    expect(http.post).not.toHaveBeenCalled()
    guardianAccountAPI.recordActivity()
    expect(http.post).toHaveBeenCalledExactlyOnceWith('/guardian/account/activity')
  })
  it('sends exact lifecycle confirmations to own preview and withdrawal', () => {
    guardianAccountAPI.preview(request)
    guardianAccountAPI.withdraw(request)
    expect(http.post).toHaveBeenNthCalledWith(1, '/guardian/account/preview', request)
    expect(http.post).toHaveBeenNthCalledWith(2, '/guardian/account/withdraw', request)
  })
  it('keeps global expiry management independent from academy-admin routes', () => {
    operatorGuardianPrivacyAPI.getExpired()
    operatorGuardianPrivacyAPI.preview(12, request)
    operatorGuardianPrivacyAPI.purge(12, request)
    expect(http.get).toHaveBeenCalledExactlyOnceWith('/operator/guardian-privacy/expired')
    expect(http.post).toHaveBeenNthCalledWith(1, '/operator/guardian-privacy/12/preview', request)
    expect(http.post).toHaveBeenNthCalledWith(2, '/operator/guardian-privacy/12/purge', request)
  })
  it('uses global metadata-only Kakao queue endpoints with exact job confirmation', () => {
    operatorGuardianPrivacyAPI.getJobs()
    operatorGuardianPrivacyAPI.retry(15, 15)
    expect(http.get).toHaveBeenCalledExactlyOnceWith('/operator/guardian-privacy/kakao-unlinks')
    expect(http.post).toHaveBeenCalledExactlyOnceWith('/operator/guardian-privacy/kakao-unlinks/15/retry', { confirmationJobId: 15 })
  })
})
