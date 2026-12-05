import client from './client'
export type NotebookScenario =
  | 'SUCCESS'
  | 'UNREADABLE'
  | 'TIMEOUT'
  | 'RATE_LIMIT'
  | 'MATH_FAILED'
  | 'IMAGE_FAILED'
export type NotebookState =
  | 'QUEUED'
  | 'READING'
  | 'SOLVING'
  | 'VERIFYING'
  | 'RENDERING'
  | 'CHECKING_IMAGE'
  | 'SUCCEEDED'
  | 'FAILED'
  | 'REVIEW_REQUIRED'
export interface NotebookConfig {
  enabled: boolean
  mode: 'mock'
  fixture: string
  sampleQuestion: string
  dailySolutionLimit: number
  retentionMinutes: number
  notice: string
}
export interface NotebookSolution {
  title: string
  steps: string[]
  answer: string
  diagram: string
  drawings?: NotebookDrawing[] | null
}
export interface NotebookDrawing {
  afterStep: number
  height: number
  shapes: { kind: 'ellipse' | 'line' | 'arrow'; x1: number; y1: number; x2: number; y2: number }[]
  labels: { text: string; x: number; y: number }[]
}
export interface NotebookJob {
  id: string
  kind: 'READ' | 'SOLUTION'
  state: NotebookState
  mode: 'mock' | 'live'
  question: string
  uncertainties: string[]
  solution: NotebookSolution | null
  renderMode?: 'SERVER_IMAGE' | 'CLIENT_HANDWRITING' | 'NONE'
  imageAvailable: boolean
  verified: boolean
  message: string
  expiresAt: string
  verification?: NotebookVerification | null
}
export interface NotebookVerification {
  stage: 'MATH' | 'IMAGE'
  verdict: 'PASSED' | 'MISMATCH' | 'UNCERTAIN' | 'INVALID_RESPONSE' | 'UNAVAILABLE'
  issues: {
    category:
      | 'SIGN'
      | 'FRACTION'
      | 'EXPONENT_ROOT'
      | 'CONDITION'
      | 'CALCULATION'
      | 'ANSWER'
      | 'OMISSION'
      | 'EXTRA_CONTENT'
      | 'DIAGRAM'
      | 'UNREADABLE'
      | 'OTHER'
    location: string
    expected: string
    observed: string
    reason: string
  }[]
}
export interface NotebookLiveConfig {
  enabled: boolean
  ready: boolean
  preview: boolean
  mode: 'live'
  dailyLimit: number
  remainingToday: number
  dailyLimitReached: boolean
  personalDailyLimitExempt?: boolean
  renderMode?: 'SERVER_IMAGE' | 'CLIENT_HANDWRITING'
  retentionMinutes: number
  notice: string
}
export const solutionNotebookAPI = {
  liveConfig: () =>
    client.get<NotebookLiveConfig>('/solution-notebook/live-config').then((r) => r.data),
  livePhoto: (image: Blob, rotation: number) =>
    client
      .post<NotebookJob>('/solution-notebook/live-jobs', image, {
        params: { rotation },
        timeout: 60000,
        headers: { 'Content-Type': image.type, 'X-Notebook-Consent': 'notebook-v1' },
      })
      .then((r) => r.data),
  liveStatus: (id: string, signal?: AbortSignal) =>
    client
      .get<NotebookJob>(`/solution-notebook/live-jobs/${encodeURIComponent(id)}`, { signal })
      .then((r) => r.data),
  liveImage: (id: string) =>
    client
      .get<Blob>(`/solution-notebook/live-jobs/${encodeURIComponent(id)}/image`, {
        responseType: 'blob',
      })
      .then((r) => r.data),
  liveRemove: (id: string) =>
    client.delete(`/solution-notebook/live-jobs/${encodeURIComponent(id)}`).then(() => undefined),
  trialConfig: () =>
    client
      .get<{
        ready: boolean
        used: boolean
        mode: 'live'
        notice: string
      }>('/solution-notebook/trial-config')
      .then((r) => r.data),
  photo: (image: Blob, rotation: number) =>
    client
      .post<NotebookJob>('/solution-notebook/photo-jobs', image, {
        params: { rotation },
        headers: { 'Content-Type': image.type, 'X-Notebook-Consent': 'sample-v1' },
      })
      .then((r) => r.data),
  photoStatus: (id: string, signal?: AbortSignal) =>
    client
      .get<NotebookJob>(`/solution-notebook/photo-jobs/${encodeURIComponent(id)}`, { signal })
      .then((r) => r.data),
  photoImage: (id: string) =>
    client
      .get<Blob>(`/solution-notebook/photo-jobs/${encodeURIComponent(id)}/image`, {
        responseType: 'blob',
      })
      .then((r) => r.data),
  photoRemove: (id: string) =>
    client.delete(`/solution-notebook/photo-jobs/${encodeURIComponent(id)}`).then(() => undefined),
  config: () => client.get<NotebookConfig>('/solution-notebook/config').then((r) => r.data),
  read: (fixture: string, scenario: NotebookScenario) =>
    client
      .post<NotebookJob>('/solution-notebook/read-jobs', { fixture, scenario })
      .then((r) => r.data),
  solve: (request: {
    readJobId: string
    question: string
    confirmed: boolean
    grade: string
    depth: 'standard' | 'detailed'
    scenario: NotebookScenario
  }) => client.post<NotebookJob>('/solution-notebook/solution-jobs', request).then((r) => r.data),
  status: (id: string, signal?: AbortSignal) =>
    client
      .get<NotebookJob>(`/solution-notebook/jobs/${encodeURIComponent(id)}`, { signal })
      .then((r) => r.data),
  image: (id: string) =>
    client
      .get<Blob>(`/solution-notebook/jobs/${encodeURIComponent(id)}/image`, {
        responseType: 'blob',
      })
      .then((r) => r.data),
  remove: (id: string) =>
    client.delete(`/solution-notebook/jobs/${encodeURIComponent(id)}`).then(() => undefined),
}
