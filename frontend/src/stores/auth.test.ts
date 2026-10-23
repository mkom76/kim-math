import { createPinia, setActivePinia } from 'pinia'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { useAuthStore } from './auth'

const { getCurrentUser, logout, unregisterPush, clearCredential } = vi.hoisted(() => ({
  getCurrentUser: vi.fn(), logout: vi.fn(), unregisterPush: vi.fn(), clearCredential: vi.fn(),
}))
vi.mock('@/api/client', () => ({ authAPI: { getCurrentUser, logout } }))
vi.mock('@/utils/push', () => ({ unregisterPushToken: unregisterPush }))
vi.mock('@/utils/credentialStore', () => ({ clearCredential }))

describe('auth student policy state', () => {
  beforeEach(() => {
    setActivePinia(createPinia())
    getCurrentUser.mockReset()
    logout.mockReset().mockResolvedValue(undefined)
    unregisterPush.mockReset().mockResolvedValue(undefined)
    clearCredential.mockReset().mockResolvedValue(undefined)
  })

  it('hydrates the student gate and clears it after a refreshed agreement', async () => {
    const store = useAuthStore()
    getCurrentUser.mockResolvedValue({ data: { userId: 1, role: 'STUDENT', studentConsentRequired: true } })
    await store.loadCurrentUser()
    expect(store.studentConsentRequired).toBe(true)
    getCurrentUser.mockResolvedValue({ data: { userId: 1, role: 'STUDENT', studentConsentRequired: false } })
    await store.loadCurrentUser()
    expect(store.studentConsentRequired).toBe(false)
  })

  it.each(['TEACHER', 'GUARDIAN'])('does not apply a stale student flag to %s', async role => {
    getCurrentUser.mockResolvedValue({ data: { userId: 1, role, studentConsentRequired: true } })
    const store = useAuthStore()
    await store.loadCurrentUser()
    expect(store.studentConsentRequired).toBe(false)
  })

  it('can logout and clear the pending gate without sending an agreement', async () => {
    const store = useAuthStore()
    store.userId = 1
    store.role = 'STUDENT'
    store.studentConsentRequired = true
    await store.logout()
    expect(logout).toHaveBeenCalledOnce()
    expect(unregisterPush).toHaveBeenCalledOnce()
    expect(store.userId).toBeNull()
    expect(store.studentConsentRequired).toBe(false)
    expect(clearCredential).toHaveBeenCalledOnce()
  })

  it('hydrates operator permission only for teachers and clears it on logout', async () => {
    const store = useAuthStore()
    getCurrentUser.mockResolvedValue({ data: { role: 'TEACHER', guardianPrivacyOperator: true } })
    await store.loadCurrentUser()
    expect(store.guardianPrivacyOperator).toBe(true)
    await store.logout()
    expect(store.guardianPrivacyOperator).toBe(false)
  })

  it.each(['STUDENT', 'GUARDIAN', undefined])('rejects a stale operator flag for %s', async role => {
    const store = useAuthStore()
    getCurrentUser.mockResolvedValue({ data: { role, guardianPrivacyOperator: true } })
    await store.loadCurrentUser()
    expect(store.guardianPrivacyOperator).toBe(false)
  })

  it('can clear a successfully deleted guardian session locally without another server request', async () => {
    const store = useAuthStore()
    store.userId = 12
    store.role = 'GUARDIAN'
    await store.clearLocalSession()
    expect(store.userId).toBeNull()
    expect(store.role).toBeNull()
    expect(clearCredential).toHaveBeenCalledOnce()
    expect(logout).not.toHaveBeenCalled()
  })
})
