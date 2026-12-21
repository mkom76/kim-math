import { describe, expect, it } from 'vitest'
import { readSheet } from 'read-excel-file/browser'
import write from 'write-excel-file/browser'
import type { Student } from '@/api/client'
import { contactForm, contactWorkbook, headers, maskContact, maxRows, previewContact, previewSheet } from './guardianContacts'

const student: Student = {
  id: 4, name: '김학생', school: '중학교', grade: '중1', guardianContactVersion: 2,
  parentPhone: '010-1234-1234', parentName: '기존이름', pin: '1590',
}
const other = { ...student, id: 5, guardianContactVersion: 0, parentPhone: undefined }

describe('보호자 연락처', () => {
  it('writes an XLSX without PIN or contact data and reads numeric phone cells', async () => {
    const template = await contactWorkbook([student, other])
    const rows = await readSheet(await template.toArrayBuffer(), { worker: false })
    expect(rows[0]).toEqual(headers)
    expect(rows[1]).toEqual(['4', '김학생', null, null, null, null, '2'])
    expect(rows[2]).toEqual(['5', '김학생', null, null, null, null, '0'])
    const filled = write([
      headers.map(value => ({ value })),
      [{ value: 4 }, { value: '김학생' }, null, null, null, { value: 1098765432 }, { value: 2 }],
    ])
    const data = await readSheet(await filled.toArrayBuffer(), { worker: false })
    const [preview] = previewSheet(data, [student])
    expect(preview?.update).toEqual({
      studentId: 4, studentName: '김학생', version: 2, secondaryParentPhone: '010-9876-5432',
    })
  })

  it('handles namesakes by ID, skipping untouched rows and unchanged fields', () => {
    const data = [
      headers,
      ['4', '김학생', '', '01012341234', '', '', '2'],
      ['5', '김학생', '', '010-2222-3333', '두번째', '010 5555 6666', '0'],
      ['6', '이동한 학생', '', '', '', '', '0'],
    ]
    const result = previewSheet(data, [student, other])
    expect(result).toHaveLength(2)
    expect(result[0]?.update).toBeUndefined()
    expect(result[1]?.update).toEqual({
      studentId: 5, studentName: '김학생', version: 0,
      parentPhone: '010-2222-3333', secondaryParentName: '두번째', secondaryParentPhone: '010-5555-6666',
    })
    expect(maskContact(student.parentPhone!)).toBe('010-****-**34')
  })

  it('rejects stale, missing, duplicate and mismatched identities and invalid contact combinations', () => {
    for (const row of [
      ['7', '김학생', '보호자', '01011112222', '', '', '2'],
      ['4', '다른 학생', '', '01011112222', '', '', '2'],
      ['4', '김학생', '', '01011112222', '', '', '1'],
      ['4', '김학생', '', '01011112222', '', '', ''],
      ['4', '김학생', '', '01012', '', '', '2'],
      ['4', '김학생', '', '', '다른 보호자', '', '2'],
      ['4', '김학생', '', '', '', '01012341234', '2'],
      ['4', '김학생', '01011112222', '', '', '', '2'],
    ]) {
      const [result] = previewSheet([headers, row], [student])
      expect(result?.error).toBeTruthy()
      expect(result?.update).toBeUndefined()
    }
    const row = ['4', '김학생', '', '01011112222']
    expect(previewSheet([row, row], [student])[1]?.error).toContain('중복')
    expect(() => previewSheet([['학생 ID', '학생명', '대표 전화번호', '보호자명'], row], [student])).toThrow('열 순서')
    expect(() => previewSheet(Array(maxRows + 1).fill(row), [student])).toThrow('500명')
  })

  it('only deletes an optional contact through an explicit single edit', () => {
    const both = { ...student, secondaryParentName: '보호자2', secondaryParentPhone: '010-2222-3333' }
    const form = contactForm(both)
    form.secondaryParentName = ''
    form.secondaryParentPhone = ''
    expect(previewContact(both, form).update).toEqual({
      studentId: 4, studentName: '김학생', version: 2, secondaryParentName: '', secondaryParentPhone: '',
    })
    form.parentPhone = ''
    expect(previewContact(both, form).error).toContain('대표 전화번호')
  })
})
