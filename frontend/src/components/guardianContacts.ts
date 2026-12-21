import type { GuardianContactUpdate, Student } from '@/api/client'
import type { SheetData } from 'read-excel-file/browser'

const contactFields = {
  parentName: '대표 보호자명',
  parentPhone: '대표 전화번호',
  secondaryParentName: '추가 보호자명',
  secondaryParentPhone: '추가 전화번호',
}
type Field = keyof typeof contactFields
const fields = Object.keys(contactFields) as Field[]
type ContactForm = Record<Field, string>
export const headers = ['학생 ID', '학생명', ...Object.values(contactFields), '버전']
export const maxRows = 500

export function contactForm(s?: Student): ContactForm {
  return {
    parentName: s?.parentName ?? '',
    parentPhone: s?.parentPhone ?? '',
    secondaryParentName: s?.secondaryParentName ?? '',
    secondaryParentPhone: s?.secondaryParentPhone ?? '',
  }
}

export function maskContact(phone: string) {
  const digits = phone.replace(/\D/g, '')
  return digits.length >= 7 ? digits.slice(0, 3) + '-****-**' + digits.slice(-2) : '번호 확인'
}

function normalizePhone(raw: string) {
  // Excel may drop the leading zero when a phone cell is stored as a number.
  const digits = raw.replace(/[ -]/g, '').replace(/^1(0\d{8}|[16789]\d{7,8})$/, '01$1')
  if (!/^(010\d{8}|01[16789]\d{7,8})$/.test(digits)) return null
  return digits.replace(/^(\d{3})(\d+)(\d{4})$/, '$1-$2-$3')
}

export interface Preview {
  row: number
  id: string
  name: string
  error?: string
  changes: { label: string; before: string; after: string }[]
  update?: GuardianContactUpdate
}

export function previewContact(student: Student, form: ContactForm, row = 1): Preview {
  const result: Preview = { row, id: String(student.id), name: student.name, changes: [] }
  if (!student.id || student.guardianContactVersion == null) {
    return { ...result, error: '수정 권한이 없습니다.' }
  }
  const update: GuardianContactUpdate = {
    studentId: student.id, studentName: student.name, version: student.guardianContactVersion,
  }
  const old = contactForm(student)
  const next = { ...form }
  for (const key of fields) {
    let value = next[key].trim()
    if (next[key] === old[key] || value === old[key]) continue
    if (key.endsWith('Phone') && value) {
      const formatted = normalizePhone(value)
      if (!formatted) return { ...result, error: contactFields[key] + ' 형식을 확인해 주세요.' }
      value = formatted
      if (normalizePhone(old[key]) === value) continue
    } else if (/^[\d -]{8,}$/.test(value)) {
      return { ...result, error: contactFields[key] + '에 전화번호가 입력되었습니다. 열 순서를 확인해 주세요.' }
    } else if (value.length > 50) {
      return { ...result, error: contactFields[key] + '은 50자 이내로 입력해 주세요.' }
    }
    next[key] = update[key] = value
    result.changes.push({ label: contactFields[key], before: old[key], after: value })
  }
  if (!result.changes.length) return result
  if (!next.parentPhone) return { ...result, error: '대표 전화번호가 필요합니다.' }
  if (next.secondaryParentName && !next.secondaryParentPhone) {
    return { ...result, error: '추가 보호자의 전화번호를 입력해 주세요.' }
  }
  if (next.secondaryParentPhone && normalizePhone(next.parentPhone) === normalizePhone(next.secondaryParentPhone)) {
    return { ...result, error: '대표 번호와 추가 번호가 같습니다.' }
  }
  return { ...result, update }
}

export function previewSheet(data: SheetData, students: Student[]): Preview[] {
  const roster = new Map(students.map(s => [String(s.id), s]))
  const seen = new Set<string>()
  const results: Preview[] = []
  const cellText = (v: unknown) => String(v ?? '').trim()
  const hasHeader = cellText(data[0]?.[0]).replace(/\s/g, '') === '학생ID'
  const columns = data[0]?.length ?? 0
  if (hasHeader && (columns < 4 || !data[0]?.every((h, i) => cellText(h) === headers[i]))) {
    throw new Error('열 순서가 다릅니다. 내려받은 양식의 제목과 순서를 확인해 주세요.')
  }
  for (let i = hasHeader ? 1 : 0; i < data.length; i++) {
    const cells = Array.from(data[i] ?? [], cellText)
    // A template can contain the entire roster. Only entered rows count towards the limit.
    if (!cells.slice(2, 6).some(Boolean) && !cells.slice(headers.length).some(Boolean)) continue
    if (results.length === maxRows) throw new Error('한 번에 ' + maxRows + '명까지 처리할 수 있습니다.')
    const [id = '', name = ''] = cells
    const student = roster.get(id)
    let error = ''
    if (!/^\d+$/.test(id) || !student) error = '목록에 없는 학생 ID입니다.'
    else if (seen.has(id)) error = '학생 ID가 중복됩니다.'
    else if (name !== student.name.trim()) error = '학생명이 일치하지 않습니다.'
    else if (cells.slice(headers.length).some(Boolean)) error = '양식 밖의 열을 확인해 주세요.'
    else if (((hasHeader && columns === headers.length) || cells[6]) && cells[6] !== String(student.guardianContactVersion)) {
      error = '연락처가 변경되었습니다. 최신 양식을 사용해 주세요.'
    }
    seen.add(id)
    const form = contactForm(student)
    // An empty spreadsheet cell is never a deletion.
    fields.forEach((key, index) => {
      const value = cells[index + 2]
      if (value) form[key] = value
    })
    results.push(error || !student
      ? { row: i + 1, id, name, error, changes: [] }
      : previewContact(student, form, i + 1))
  }
  if (!results.length) throw new Error('확인할 데이터가 없습니다.')
  return results
}

export async function contactWorkbook(students: Student[]) {
  const { default: write } = await import('write-excel-file/browser')
  return write([
    headers.map(value => ({
      value, fontWeight: 'bold' as const, backgroundColor: '#E5EFFD', height: 23,
    })),
    ...students.map(s => [
      { value: String(s.id), type: String }, { value: s.name, type: String },
      ...fields.map(() => ({ value: '', format: '@', type: String })),
      { value: String(s.guardianContactVersion), type: String },
    ]),
  ], {
    sheet: '보호자 연락처', stickyRowsCount: 1,
    columns: [13, 18, 20, 23, 20, 23, 10].map(width => ({ width })),
  })
}
