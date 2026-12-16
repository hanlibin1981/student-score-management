import { describe, expect, it } from 'vitest'
import {
  appendStudentRows,
  deleteSuccessMessage,
  normalizeRankCells,
  rowHasAnyScore,
  toResultItems,
  toScoreItems
} from './scoreSession'

const exams = [{ examId: 1 }, { examId: 2 }]

describe('toScoreItems', () => {
  it('flattens every filled cell into a batch item', () => {
    const rows = [
      { studentId: 10, scores: { 1: 88, 2: 90 } },
      { studentId: 11, scores: { 1: 70 } }
    ]

    expect(toScoreItems(rows, exams)).toEqual([
      { studentId: 10, examId: 1, score: 88, classRank: null, gradeRank: null },
      { studentId: 10, examId: 2, score: 90, classRank: null, gradeRank: null },
      { studentId: 11, examId: 1, score: 70, classRank: null, gradeRank: null }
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
      { studentId: 10, examId: 1, score: 0, classRank: null, gradeRank: null }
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

describe('toScoreItems ranks', () => {
  it('carries subject ranks', () => {
    const rows = [{
      studentId: 10,
      scores: { 1: 88 },
      ranks: { 1: { classRank: 3, gradeRank: 9 } }
    }]
    expect(toScoreItems(rows, exams)).toEqual([
      { studentId: 10, examId: 1, score: 88, classRank: 3, gradeRank: 9 }
    ])
  })
})

describe('normalizeRankCells', () => {
  it('fills missing rank cells for every visible exam', () => {
    expect(normalizeRankCells([{ studentId: 9 }], exams)).toEqual([
      {
        studentId: 9,
        ranks: {
          1: { classRank: null, gradeRank: null },
          2: { classRank: null, gradeRank: null }
        }
      }
    ])
  })

  it('keeps existing ranks and does not mutate the input row', () => {
    const rows = [{ studentId: 9, ranks: { 1: { classRank: 3, gradeRank: 8 } } }]
    const normalized = normalizeRankCells(rows, exams)
    expect(normalized[0].ranks[1]).toEqual({ classRank: 3, gradeRank: 8 })
    expect(normalized[0]).not.toBe(rows[0])
    expect(rows[0].ranks[2]).toBeUndefined()
  })
})

describe('toResultItems', () => {
  it('keeps rows with a total or any total rank', () => {
    expect(toResultItems([
      { studentId: 1, totalScore: 400, classRank: null, gradeRank: null },
      { studentId: 2, totalScore: null, classRank: 5, gradeRank: null },
      { studentId: 3, totalScore: null, classRank: null, gradeRank: null }
    ], 7)).toEqual([
      { studentId: 1, sessionId: 7, totalScore: 400, classRank: null, gradeRank: null },
      { studentId: 2, sessionId: 7, totalScore: null, classRank: 5, gradeRank: null }
    ])
  })

  it('normalizes empty strings to null', () => {
    expect(toResultItems([
      { studentId: 1, totalScore: '', classRank: '', gradeRank: 3 }
    ], 7)).toEqual([
      { studentId: 1, sessionId: 7, totalScore: null, classRank: null, gradeRank: 3 }
    ])
  })
})
