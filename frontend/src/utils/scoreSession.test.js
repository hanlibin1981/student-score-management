import { describe, expect, it } from 'vitest'
import { deleteSuccessMessage, rowHasAnyScore, toScoreItems } from './scoreSession'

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
