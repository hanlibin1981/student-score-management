import { describe, expect, it } from 'vitest'
import {
  buildConfirmRows,
  normalizeCourseName,
  remapSubjects,
  validateResult
} from './scoreImport'

describe('score import helpers', () => {
  it('normalizes course names and aliases', () => {
    expect(normalizeCourseName('语文（年级共约600人）-得分')).toBe('语文')
    expect(normalizeCourseName('政治')).toBe('思想政治')
    expect(normalizeCourseName(' 思 政 ')).toBe('思想政治')
  })

  it('remaps subjects to a session', () => {
    const result = {
      sessionId: null,
      subjects: [
        { courseName: '语文', score: 88, matched: false, courseId: 5, fullScore: 150 },
        { courseName: '物理', score: 70, matched: false }
      ]
    }
    const detail = {
      id: 10,
      name: '月考',
      exams: [{ examId: 1, courseId: 5, courseName: '语文', fullScore: 150 }]
    }
    const remapped = remapSubjects(result, detail)
    expect(remapped.sessionId).toBe(10)
    expect(remapped.subjects[0].matched).toBe(true)
    expect(remapped.subjects[0].autoCreate).toBe(false)
    expect(remapped.subjects[0].courseId).toBe(5)
    expect(remapped.subjects[1].matched).toBe(false)
    expect(remapped.subjects[1].autoCreate).toBe(true)
  })

  it('keeps autoCreate subjects when remapping', () => {
    const result = {
      sessionId: 2,
      subjects: [
        { courseName: '语文', courseId: 5, fullScore: 150, matched: false, autoCreate: true }
      ]
    }
    const remapped = remapSubjects(result, { id: 3, name: '期中考试', exams: [] })
    expect(remapped.subjects[0].autoCreate).toBe(true)
    expect(remapped.subjects[0].courseId).toBe(5)
    expect(remapped.subjects[0].fullScore).toBe(150)
  })

  it('validates missing student or session', () => {
    expect(validateResult({ success: true, studentId: null, sessionId: 1, subjects: [] }))
      .toContain('请选择学生')
    expect(validateResult({ success: true, studentId: 1, sessionId: null, subjects: [] }))
      .toContain('请选择考试场次')
  })

  it('validates autoCreate full score', () => {
    const errors = validateResult({
      success: true,
      studentId: 1,
      sessionId: 2,
      subjects: [{
        courseName: '物理',
        matched: false,
        autoCreate: true,
        courseId: null,
        fullScore: 0,
        score: 80
      }]
    })
    expect(errors.join('')).toContain('满分')
  })

  it('builds confirm rows with total fallback and skips unmatched', () => {
    const rows = buildConfirmRows([{
      success: true,
      studentId: 9,
      sessionId: 10,
      totalScore: null,
      classRank: 1,
      gradeRank: 2,
      subjects: [
        { matched: true, courseId: 5, score: 88 },
        { matched: false, courseId: null, score: 70 }
      ]
    }])
    expect(rows).toHaveLength(1)
    expect(rows[0].subjects).toEqual([
      { courseId: 5, courseName: null, score: 88, fullScore: null, classRank: null, gradeRank: null }
    ])
    expect(rows[0].totalScore).toBe(88)
  })

  it('includes autoCreate subjects in confirm rows', () => {
    const rows = buildConfirmRows([{
      success: true,
      studentId: 1,
      sessionId: 2,
      totalScore: null,
      subjects: [
        { courseName: '语文', matched: false, autoCreate: true, courseId: 5, fullScore: 150, score: 99 },
        { courseName: '物理', matched: false, autoCreate: true, courseId: null, fullScore: 100, score: 80 }
      ]
    }])
    expect(rows[0].subjects).toEqual([
      { courseId: 5, courseName: null, score: 99, fullScore: 150, classRank: null, gradeRank: null },
      { courseId: null, courseName: '物理', score: 80, fullScore: 100, classRank: null, gradeRank: null }
    ])
    expect(rows[0].totalScore).toBe(179)
  })
})
