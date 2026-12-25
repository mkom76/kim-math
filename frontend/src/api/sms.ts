import client from './client'

export interface SmsAccount {
  available: boolean
  connected: boolean
  userId?: string
  sender?: string
  message?: string
}

export interface SmsBalance {
  balance: number
  point: number
  smsPrice: number
  lmsPrice: number
  smsRemaining: number
  lmsRemaining: number
}

export type SmsBatchStatus = 'DRAFT' | 'SENDING' | 'ACCEPTED' | 'PARTIAL' | 'FAILED' | 'UNKNOWN' | 'TESTED'

export interface SmsBatch {
  id: number
  purpose: 'GENERAL' | 'DIRECT'
  status: SmsBatchStatus
  messageType: 'SMS' | 'LMS'
  sender: string
  assistantClassId?: number | null
  billing?: { ownerName: string; className: string; estimatedCost: number } | null
  testMode: boolean
  createdAt: string
  providerMessageId?: string
  note?: string
  recipients: {
    studentId: number | null
    studentName: string
    phone: string
    text: string
    deliveryState?: string
  }[]
  skipped: { studentId: number; studentName: string; reason: string }[]
}

export type SmsBatchSummary = Pick<SmsBatch, 'id' | 'createdAt' | 'status' | 'messageType' | 'testMode' | 'purpose' | 'assistantClassId'> & {
  actorName?: string
  ownerName?: string
  className?: string | null
  recipientCount: number
}

export const smsAPI = {
  getAccount: () => client.get<SmsAccount>('/sms/account'),
  saveAccount: (data: { apiKey: string; apiSecret: string; sender: string }) =>
    client.put<SmsAccount>('/sms/account', data),
  disconnectAccount: () => client.delete('/sms/account'),
  getBalance: () => client.get<SmsBalance>('/sms/balance'),
  preview: (data: { requestId: string; message: string } & (
    { purpose: 'GENERAL'; studentIds: number[]; assistantClassId?: number } | { purpose: 'DIRECT'; phones: string[] }
  )) =>
    client.post<SmsBatch>('/sms/batches/preview', data),
  send: (id: number) => client.post<SmsBatch>(`/sms/batches/${id}/send`),
  getBatches: () => client.get<SmsBatchSummary[]>('/sms/batches'),
  getBatch: (id: number) => client.get<SmsBatch>(`/sms/batches/${id}`),
  refresh: (id: number) => client.post<SmsBatch>(`/sms/batches/${id}/refresh`),
}

export const smsStatusLabel: Record<SmsBatchStatus, string> = {
  DRAFT: '미리보기', SENDING: '접수 처리 중', ACCEPTED: '발송 접수', PARTIAL: '일부 접수',
  FAILED: '발송 실패', UNKNOWN: '접수 여부 확인 필요', TESTED: '모의 발송 완료',
}

export function smsError(error: unknown, fallback: string): string {
  const response = (error as { response?: { data?: { message?: unknown } } })?.response
  return typeof response?.data?.message === 'string' ? response.data.message : fallback
}
