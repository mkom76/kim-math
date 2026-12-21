import type { GuardianContact, GuardianContactUpdate, Student } from '@/api/client'
import type { SheetData } from 'read-excel-file/browser'

export const headers = ['학생 ID', '학생명', '보호자명·관계', '전화번호', '대표', '문자 수신', '삭제', '연락처 ID', '버전', '현재 상태 (참고)']
export const maxStudents = 500

export function emptyContact(primary = false): GuardianContact {
  return { name: '', phone: '', primary, smsEnabled: false }
}

export function contactForm(student?: Student): GuardianContact[] {
  return (student?.guardianContacts ?? []).map(contact => ({ ...contact }))
}

export function maskContact(phone: string) {
  const digits = phone.replace(/\D/g, '')
  return digits.length >= 7 ? digits.slice(0, 3) + '-****-**' + digits.slice(-2) : '번호 확인'
}

function normalizePhone(raw?: string | null) {
  // Excel sometimes drops the leading zero from numeric phone cells.
  const digits = (raw ?? '').trim().replace(/[ -]/g, '').replace(/^1(0\d{8}|[16789]\d{7,8})$/, '01$1')
  if (!/^(010\d{8}|01[16789]\d{7,8})$/.test(digits)) return null
  return digits.replace(/^(\d{3})(\d+)(\d{4})$/, '$1-$2-$3')
}

export function changePhone(contact: GuardianContact, phone: string) {
  if (normalizePhone(contact.phone) !== normalizePhone(phone)) contact.smsEnabled = false
  contact.phone = phone
}

export interface Preview {
  row: string
  id: string
  name: string
  error?: string
  changes: { label: string; before: string; after: string }[]
  update?: GuardianContactUpdate
  phonesChanged?: boolean
  primaryChanged?: boolean
}

function describe(contact: GuardianContact) {
  return [contact.name, contact.phone, contact.primary ? '대표' : '', contact.smsEnabled ? '문자 수신' : '문자 미수신']
    .filter(Boolean).join(' · ')
}

export function previewContact(student: Student, form: GuardianContact[], row = '1'): Preview {
  const result: Preview = { row, id: String(student.id), name: student.name, changes: [] }
  if (!student.id || student.guardianContactVersion == null) {
    return { ...result, error: '수정 권한이 없습니다.' }
  }
  if (form.length && form.filter(c => c.primary).length !== 1) {
    return { ...result, error: '대표 보호자를 한 명 지정해 주세요.' }
  }
  if (!form.length && student.status === 'PENDING_CONSENT') {
    return { ...result, error: '동의 대기 중인 학생은 대표 보호자가 필요합니다.' }
  }

  const original = student.guardianContacts ?? []
  const remaining = new Map(original.map(c => [c.id, c]))
  const contacts: GuardianContact[] = []
  const phones = new Set<string>()
  for (const [index, input] of form.entries()) {
    const label = '보호자 ' + (index + 1)
    const old = input.id ? remaining.get(input.id) : undefined
    if (input.id && !old) return { ...result, error: '연락처 ID를 확인해 주세요.' }
    if (old) remaining.delete(old.id)
    const name = input.name?.trim() || null
    if (name && (name.length > 50 || /^[\d -]{8,}$/.test(name))) {
      return { ...result, error: label + '의 이름 또는 관계를 확인해 주세요.' }
    }
    const formatted = normalizePhone(input.phone)
    const unchanged = old && (input.phone === old.phone || (formatted && formatted === normalizePhone(old.phone)))
    const phone = unchanged ? old.phone : formatted
    if ((!formatted && (!unchanged || input.smsEnabled)) || (input.primary && !phone)) {
      return { ...result, error: label + '의 휴대폰 번호를 확인해 주세요.' }
    }
    if (phone && phones.has(formatted ?? phone)) {
      return { ...result, error: '같은 학생에게 중복된 전화번호가 있습니다.' }
    }
    if (phone) phones.add(formatted ?? phone)
    const contact = { ...input, phone, name }
    contacts.push(contact)
    if (!old || old.name !== contact.name || old.phone !== contact.phone ||
        old.primary !== contact.primary || old.smsEnabled !== contact.smsEnabled) {
      result.changes.push({ label, before: old ? describe(old) : '', after: describe(contact) })
    }
  }

  const removedIds: string[] = []
  for (const old of remaining.values()) {
    if (!old.id) return { ...result, error: '연락처 목록을 새로고침해 주세요.' }
    removedIds.push(old.id)
    result.changes.push({ label: '삭제 ' + removedIds.length, before: describe(old), after: '삭제' })
  }
  if (!result.changes.length) return result
  const previous = original.find(c => c.primary)
  const next = contacts.find(c => c.primary)
  result.primaryChanged = previous?.phone !== next?.phone || previous?.name !== next?.name
  result.phonesChanged = original.length !== contacts.length ||
    original.some(c => c.phone && !phones.has(normalizePhone(c.phone) ?? c.phone))
  result.update = {
    studentId: student.id, studentName: student.name, version: student.guardianContactVersion,
    contacts, removedIds,
  }
  return result
}

function flag(value: string, field: string) {
  if (!value) return undefined
  if (/^(o|y|1|true|예)$/i.test(value)) return true
  if (/^(x|n|0|false|아니오)$/i.test(value)) return false
  throw new Error(field + ' 열에는 O 또는 X를 입력해 주세요.')
}

interface SheetRow {
  line: number
  cells: string[]
}

function previewStudent(rows: SheetRow[], student: Student | undefined, requireVersion: boolean): Preview {
  const form = contactForm(student)
  const byId = new Map(form.map(c => [c.id, c]))
  const seen = new Set<string>()
  const removed = new Set<string>()
  let chosen: GuardianContact | undefined
  let firstNew: GuardianContact | undefined
  for (const { line, cells } of rows) {
    const [id = '', name = '', guardian, phone, primary = '', sms = '', remove = '', contactId, version, hint] = cells
    try {
      if (!student || !/^\d+$/.test(id)) throw new Error('목록에 없는 학생 ID입니다.')
      if (name !== student.name.trim()) throw new Error('학생명이 일치하지 않습니다.')
      if (cells.slice(headers.length).some(Boolean)) throw new Error('양식 밖의 열을 확인해 주세요.')
      if ((requireVersion || contactId || version) && version !== String(student.guardianContactVersion)) {
        throw new Error('연락처 버전이 다릅니다. 최신 양식을 사용해 주세요.')
      }
      if (contactId && seen.has(contactId)) throw new Error('연락처 ID가 중복됩니다.')
      if (contactId) seen.add(contactId)
      const contact = contactId ? byId.get(contactId) : emptyContact()
      if (!contact || (!contactId && hint && hint !== '신규')) throw new Error('학생과 연락처 ID를 확인해 주세요.')
      if (flag(remove, '삭제')) {
        if (!contactId || guardian || phone || primary || sms) {
          throw new Error('기존 연락처의 삭제 열에만 O를 입력해 주세요.')
        }
        removed.add(contactId)
        continue
      }
      const isPrimary = flag(primary, '대표')
      if (!contactId) {
        if (!phone) throw new Error('신규 보호자의 전화번호가 필요합니다.')
        if (!firstNew && isPrimary !== false) firstNew = contact
        form.push(contact)
      }
      if (guardian) contact.name = guardian
      if (phone) changePhone(contact, phone)
      contact.smsEnabled = flag(sms, '문자 수신') ?? contact.smsEnabled
      if (isPrimary === true) {
        if (chosen) throw new Error('대표 보호자를 두 명 이상 선택했습니다.')
        chosen = contact
      } else if (isPrimary === false) {
        contact.primary = false
      }
    } catch (e) {
      return { row: String(line), id, name, changes: [], error: (e as Error).message }
    }
  }
  const kept = form.filter(c => !c.id || !removed.has(c.id))
  if (!byId.size && !chosen) chosen = firstNew
  if (chosen) kept.forEach(c => { c.primary = c === chosen })
  return previewContact(student!, kept, rows.map(r => r.line).join(', '))
}

export function previewSheet(data: SheetData, students: Student[]): Preview[] {
  const roster = new Map(students.map(s => [String(s.id), s]))
  const groups = new Map<string, SheetRow[]>()
  const cellText = (v: unknown) => String(v ?? '').trim()
  const hasHeader = cellText(data[0]?.[0]).replace(/\s/g, '') === '학생ID'
  const columns = data[0]?.length ?? 0
  if (hasHeader && (columns < 4 || !data[0]?.every((h, i) => cellText(h) === headers[i]))) {
    throw new Error('열 순서가 다릅니다. 내려받은 양식의 제목과 순서를 확인해 주세요.')
  }
  for (let i = hasHeader ? 1 : 0; i < data.length; i++) {
    const cells = Array.from(data[i] ?? [], cellText)
    if (!cells.slice(2, 7).some(Boolean) && !cells.slice(headers.length).some(Boolean)) continue
    const id = cells[0] ?? ''
    const group = groups.get(id) ?? []
    group.push({ line: i + 1, cells })
    groups.set(id, group)
    if (groups.size > maxStudents) throw new Error('한 번에 학생 ' + maxStudents + '명까지 처리할 수 있습니다.')
  }
  if (!groups.size) throw new Error('변경할 연락처를 입력해 주세요.')
  return Array.from(groups, ([id, rows]) => previewStudent(rows, roster.get(id), hasHeader && columns >= 9))
}

export async function contactWorkbook(students: Student[]) {
  const { default: write } = await import('write-excel-file/browser')
  return write([
    headers.map(value => ({ value, fontWeight: 'bold' as const, backgroundColor: '#E5EFFD', height: 23 })),
    ...students.flatMap(s => [...(s.guardianContacts ?? []), null].map((contact, index) => {
      const hint = contact
        ? ['보호자 ' + (index + 1), contact.primary ? '대표' : '', maskContact(contact.phone ?? ''),
            contact.smsEnabled ? '문자 O' : '문자 X'].filter(Boolean).join(' · ')
        : '신규'
      return [String(s.id), s.name, '', '', '', '', '', contact?.id ?? '', String(s.guardianContactVersion), hint]
        .map((value, column) => ({
          value, type: String, format: '@',
          backgroundColor: column >= 2 && column <= 6 ? '#FFFFFF' : '#F1F5F9',
        }))
    })),
  ], {
    sheet: '보호자 연락처', stickyRowsCount: 1,
    columns: [12, 15, 20, 21, 9, 13, 9, 39, 9, 47].map(width => ({ width })),
  })
}
