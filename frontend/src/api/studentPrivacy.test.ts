import { beforeEach, describe, expect, it, vi } from 'vitest'

const { http } = vi.hoisted(() => ({ http: { get: vi.fn(), post: vi.fn() } }))
vi.mock('axios', async importOriginal => {
  const actual = await importOriginal<typeof import('axios')>()
  return { ...actual, default: { ...actual.default, create: () => ({
    ...http, interceptors: { request: { use: vi.fn() }, response: { use: vi.fn() } },
  }) } }
})
import { studentPrivacyAPI } from './client'

describe('Student privacy HWPX API contract', () => {
  beforeEach(() => { http.get.mockReset(); http.post.mockReset() })

  it('loads cleanup job metadata and sends the explicit cleanup job confirmation', () => {
    studentPrivacyAPI.getPrintNotebookFiles()
    expect(http.get).toHaveBeenCalledExactlyOnceWith('/admin/student-privacy/print-notebook-files')
    studentPrivacyAPI.retryPrintNotebookFile(12, 12)
    expect(http.post).toHaveBeenCalledExactlyOnceWith('/admin/student-privacy/print-notebook-files/12/retry', { confirmationJobId: 12 })
  })

  it('sends the exact reviewed revision and separate acknowledgement with the purge request', () => {
    const request = {
      reason: 'USER_REQUEST', identityVerified: true, confirmationStudentId: 3,
      printNotebookRevision: 'reviewed-revision', printNotebookAcknowledged: true,
    } as const
    studentPrivacyAPI.purge(3, request)
    expect(http.post).toHaveBeenCalledExactlyOnceWith('/admin/student-privacy/3/purge', request)
  })
})
