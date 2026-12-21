import { describe, expect, it } from 'vitest'
import { readSheet } from 'read-excel-file/browser'
import type { Student } from '@/api/client'
import { contactForm, contactWorkbook, headers, maskContact, maxStudents, previewContact, previewSheet } from './guardianContacts'

const first = { id: 'a', name: '기존이름', phone: '010-1234-1234', primary: true, smsEnabled: true }
const second = { id: 'b', name: '두번째', phone: '010-2222-2222', primary: false, smsEnabled: false }
const student: Student = {
  id: 4, name: '김학생', school: '중학교', grade: '중1', guardianContactVersion: 2,
  parentPhone: first.phone, parentName: first.name, pin: '1590', guardianContacts: [first, second],
}
const other = { ...student, id: 5, guardianContactVersion: 0, parentPhone: undefined, guardianContacts: [] }

describe('보호자 연락처', () => {
  it('exports a masked row per contact and an empty addition row per student', async () => {
    const template = await contactWorkbook([student, other])
    const rows = await readSheet(await template.toArrayBuffer(), { worker: false })
    expect(rows[0]).toEqual(headers)
    expect(rows[1]).toEqual(['4', '김학생', null, null, null, null, null, 'a', '2', '보호자 1 · 대표 · 010-****-**34 · 문자 O'])
    expect(rows[2]?.[7]).toBe('b')
    expect(rows[3]).toEqual(['4', '김학생', null, null, null, null, null, null, '2', '신규'])
    expect(rows[4]?.[0]).toBe('5')
    for (const raw of ['1590', first.name, first.phone, second.phone]) expect(JSON.stringify(rows)).not.toContain(raw)
    expect(() => previewSheet(rows, [student, other])).toThrow('변경할 연락처')
    rows[2]![4] = 'O'
    rows[2]![5] = 'O'
    rows[3]![3] = 1098765432
    expect(previewSheet(rows, [student, other])[0]?.update).toEqual({
      studentId: 4, studentName: '김학생', version: 2, removedIds: [],
      contacts: [
        { ...first, primary: false }, { ...second, primary: true, smsEnabled: true },
        { name: null, phone: '010-9876-5432', primary: false, smsEnabled: false },
      ],
    })
  })

  it('groups noncontiguous rows by student ID, including students with the same name', () => {
    const results = previewSheet([
      ['5', '김학생', '보호자1', '01010101010'],
      ['4', '김학생', '', '', '', 'X', '', 'a', '2'],
      ['5', '김학생', '보호자2', '01020202020', '', 'O'],
      ['5', '김학생', '보호자3', '01030303030', 'O'],
      ['5', '김학생', '보호자4', '01040404040'],
    ], [student, other])
    expect(results).toHaveLength(2)
    expect(results[0]?.update?.contacts.map(c => c.primary)).toEqual([false, false, true, false])
    expect(results[0]?.update?.contacts.map(c => c.smsEnabled)).toEqual([false, true, false, false])
    expect(results[1]?.update?.contacts).toEqual([{ ...first, smsEnabled: false }, second])
    expect(results[1]?.phonesChanged).toBe(false)
    expect(maskContact(first.phone)).toBe('010-****-**34')
  })

  it('defaults to the first new contact and never carries opt-in to a changed number', () => {
    const [add, edit] = previewSheet([
      ['5', '김학생', '', '01012341234'],
      ['5', '김학생', '', '010-2222-1111'],
      ['4', '김학생', '', '01033334444', '', '', '', 'a', '2'],
    ], [student, other])
    expect(add?.update?.contacts.map(c => c.primary)).toEqual([true, false])
    expect(edit?.update?.contacts).toEqual([{ ...first, phone: '010-3333-4444', smsEnabled: false }, second])
    expect(previewSheet([['4', '김학생', '', '01012341234', '', '', '', 'a', '2']], [student])[0]?.update).toBeUndefined()
  })

  it('deletes explicitly, requires a replacement for the primary, and protects pending consent', () => {
    const remove = ['4', '김학생', '', '', '', '', 'O', 'a', '2']
    expect(previewSheet([remove], [student])[0]?.error).toContain('대표 보호자')
    const [result] = previewSheet([remove, ['4', '김학생', '', '', 'O', '', '', 'b', '2']], [student])
    expect(result?.update?.removedIds).toEqual(['a'])
    expect(result?.update?.contacts).toEqual([{ ...second, primary: true }])
    expect(previewContact({ ...student, status: 'PENDING_CONSENT' }, []).error).toContain('동의 대기')
    expect(previewContact(student, []).update?.removedIds).toEqual(['a', 'b'])
  })

  it('rejects invalid IDs, versions, duplicate numbers, ambiguous edits, and malformed flags', () => {
    const edit = ['4', '김학생', '이름', '', 'O', '', '', 'a', '2']
    for (const row of [
      ['7', '김학생', '', '01011112222', '', '', '', '', '2'],
      ['4', '다른 학생', '', '01011112222', '', '', '', '', '2'],
      ['4', '김학생', '', '01011112222', '', '', '', '', '1'],
      ['4', '김학생', '', '01011112222', '', '', '', '', ''],
      ['4', '김학생', '', '01012', '', '', '', '', '2'],
      ['4', '김학생', '', '', '', 'O', '', 'wrong', '2'],
      ['4', '김학생', '', '', '', 'maybe', '', 'a', '2'],
      ['4', '김학생', '', '', '', 'O', 'O', 'a', '2'],
      ['4', '김학생', '', '01012341234', '', '', '', '', '2'],
      ['4', '김학생', '01011112222', '', '', '', '', 'a', '2'],
    ]) {
      const [result] = previewSheet([headers, row], [student])
      expect(result?.error).toBeTruthy()
      expect(result?.update).toBeUndefined()
    }
    expect(previewSheet([edit, edit], [student])[0]?.error).toContain('중복')
    expect(previewSheet([edit, ['4', '김학생', '', '', 'O', '', '', 'b', '2']], [student])[0]?.error).toContain('두 명')
    expect(() => previewSheet([['학생 ID', '학생명', '대표 전화번호', '보호자명'], edit], [student])).toThrow('열 순서')
    const form = contactForm(student)
    form[0]!.primary = false
    expect(previewContact(student, form).error).toContain('대표')
  })

  it('limits the number of students in a batch without imposing a per-student contact cap', () => {
    const rows = Array.from({ length: maxStudents + 1 }, (_, i) => ['5', '김학생', '', String(1010000000 + i)])
    expect(previewSheet(rows, [other])[0]?.update?.contacts).toHaveLength(maxStudents + 1)
    expect(() => previewSheet(rows.map((r, i) => [String(i), ...r.slice(1)]), [other])).toThrow('500명')
  })
})
