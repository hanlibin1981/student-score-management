import { describe, expect, it } from 'vitest'
import { appendStudentRows, deleteSuccessMessage, rowHasAnyScore, toScoreItems } from './scoreSession'

const exams = [{ examId: 1 }, { examId: 2 }]

describe('toScoreItems', () => {
  it('flattens every filled cell into a batch item', () => {
    const rows = [
      { studentId: 10, scores: { 1: 88, 2: 90 } },
      { studentId: 11, scores: { 1: 70 } }
    ]

    expect(toScoreItems(rows, exams)).toEqual([
      { studentId: 10, examId: 1, score: 88 },
      { studentId: 10, examId: 2, score: 90 },
      { studentId: 11, examId: 1, score: 70 }
    ])
  })

  it('skips empty cells', () => {
    const rows = [
      { studentId: 10, scores: { 1: null, 2: undefined } },
      { studentId: 11, scores: {} },
      { studentId: 12 }
    ]

    expect(toScoreItems(rows, exams)).toEqual([])
  })

  it('keeps a zero score', () => {
    expect(toScoreItems([{ studentId: 10, scores: { 1: 0 } }], exams)).toEqual([
      { studentId: 10, examId: 1, score: 0 }
    ])
  })
})

describe('rowHasAnyScore', () => {
  const exams = [{ examId: 1 }, { examId: 2 }]

  it('is true when any visible subject has a score', () => {
    expect(rowHasAnyScore({ scores: { 1: null, 2: 0 } }, exams)).toBe(true)
  })

  it('is false when every visible subject is empty', () => {
    expect(rowHasAnyScore({ scores: {} }, exams)).toBe(false)
    expect(rowHasAnyScore({}, exams)).toBe(false)
    expect(rowHasAnyScore({ scores: { 1: '', 2: undefined } }, exams)).toBe(false)
  })

  it('ignores subjects outside the visible columns', () => {
    expect(rowHasAnyScore({ scores: { 3: 90 } }, exams)).toBe(false)
  })
})

describe('deleteSuccessMessage', () => {
  it('mentions both when scores and total were removed', () => {
    expect(deleteSuccessMessage({ scoreCount: 3, totalRemoved: true }))
      .toBe('已删除 3 条成绩及总分记录')
  })

  it('mentions only scores', () => {
    expect(deleteSuccessMessage({ scoreCount: 2, totalRemoved: false }))
      .toBe('已删除 2 条成绩')
  })

  it('mentions the total record only', () => {
    expect(deleteSuccessMessage({ scoreCount: 0, totalRemoved: true }))
      .toBe('已删除总分记录')
  })

  it('handles a missing payload', () => {
    expect(deleteSuccessMessage(null)).toBe('没有删除任何成绩')
  })
})

describe('appendStudentRows', () => {
  const students = [
    { id: 1, studentNo: '2026001', name: '张伟', className: '软件工程2601' },
    { id: 2, studentNo: '2026002', name: '王芳', className: '软件工程2601' }
  ]

  it('appends selected students as empty rows', () => {
    const rows = [{ studentId: 9, studentNo: 'X', studentName: '旧生', scores: { 1: 80 } }]
    expect(appendStudentRows(rows, students, [1, 2])).toEqual([
      rows[0],
      {
        studentId: 1, studentNo: '2026001', studentName: '张伟', className: '软件工程2601',
        scores: {}, ranks: {}, totalScore: null, classRank: null, gradeRank: null
      },
      {
        studentId: 2, studentNo: '2026002', studentName: '王芳', className: '软件工程2601',
        scores: {}, ranks: {}, totalScore: null, classRank: null, gradeRank: null
      }
    ])
  })

  it('skips students already in the table', () => {
    const rows = [{ studentId: 1 }]
    expect(appendStudentRows(rows, students, [1, 2])).toHaveLength(2)
  })

  it('returns the original array when nothing is added', () => {
    const rows = [{ studentId: 1 }]
    expect(appendStudentRows(rows, students, [1])).toBe(rows)
  })

  it('ignores ids outside the candidate list', () => {
    expect(appendStudentRows([], students, [99])).toEqual([])
  })
})
