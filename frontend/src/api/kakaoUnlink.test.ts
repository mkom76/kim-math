import { beforeEach, describe, expect, it, vi } from 'vitest'
const { http } = vi.hoisted(() => ({ http: { get: vi.fn(), post: vi.fn() } }))
vi.mock('axios', async importOriginal => {
  const actual = await importOriginal<typeof import('axios')>()
  return { ...actual, default: { ...actual.default, create: () => ({
    ...http, interceptors: { request: { use: vi.fn() }, response: { use: vi.fn() } },
  }) } }
})
import { kakaoUnlinkAPI } from './client'

describe('Kakao unlink queue API contract', () => {
  beforeEach(() => { http.get.mockReset(); http.post.mockReset() })
  it('loads only job metadata and sends the exact confirmation task ID', () => {
    kakaoUnlinkAPI.getJobs()
    expect(http.get).toHaveBeenCalledExactlyOnceWith('/admin/kakao-unlinks')
    kakaoUnlinkAPI.retry(12, 12)
    expect(http.post).toHaveBeenCalledExactlyOnceWith('/admin/kakao-unlinks/12/retry', { confirmationJobId: 12 })
  })
})
