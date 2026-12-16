/**
 * Flatten the student × subject grid into the batch-save payload.
 * Empty cells are skipped so an untouched input never overwrites a stored score.
 * @param {Array<{ studentId: number, scores?: Record<string, number|null>,
 *   ranks?: Record<string, { classRank?: number|null, gradeRank?: number|null }> }>} rows
 * @param {Array<{ examId: number }>} exams
 * @returns {Array<{ studentId: number, examId: number, score: number,
 *   classRank: number|null, gradeRank: number|null }>}
 */
export function toScoreItems(rows, exams) {
  return rows.flatMap(row =>
    exams
      .map(exam => ({
        studentId: row.studentId,
        examId: exam.examId,
        score: row.scores?.[exam.examId],
        classRank: row.ranks?.[exam.examId]?.classRank ?? null,
        gradeRank: row.ranks?.[exam.examId]?.gradeRank ?? null
      }))
      .filter(item => item.score !== null && item.score !== undefined && item.score !== '')
  )
}

/**
 * Ensure every visible subject column has a rank object so v-model can bind.
 * @param {Array<{ ranks?: Record<string, { classRank?: number|null, gradeRank?: number|null }> }>} rows
 * @param {Array<{ examId: number }>} exams
 * @returns {Array<object>}
 */
export function normalizeRankCells(rows, exams) {
  return rows.map(row => {
    const ranks = { ...(row.ranks ?? {}) }
    for (const exam of exams) {
      const rank = ranks[exam.examId]
      ranks[exam.examId] = {
        classRank: rank?.classRank ?? null,
        gradeRank: rank?.gradeRank ?? null
      }
    }
    return { ...row, ranks }
  })
}

/**
 * Build the exam_result payload: only rows carrying a total or a total rank.
 * @param {Array<{ studentId: number, totalScore?: number|string|null,
 *   classRank?: number|null, gradeRank?: number|null }>} rows
 * @param {number} sessionId
 * @returns {Array<{ studentId: number, sessionId: number, totalScore: number|null,
 *   classRank: number|null, gradeRank: number|null }>}
 */
export function toResultItems(rows, sessionId) {
  const normalize = value => (value === '' || value === undefined ? null : value)
  return rows
    .map(row => ({
      studentId: row.studentId,
      sessionId,
      totalScore: normalize(row.totalScore),
      classRank: normalize(row.classRank),
      gradeRank: normalize(row.gradeRank)
    }))
    .filter(item =>
      item.totalScore !== null || item.classRank !== null || item.gradeRank !== null)
}

/**
 * Append selected students as empty rows, skipping those already in the table.
 * @param {Array<{ studentId: number }>} rows
 * @param {Array<{ id: number, studentNo: string, name: string, className?: string }>} students
 * @param {Array<number>} studentIds
 * @returns {Array<object>}
 */
export function appendStudentRows(rows, students, studentIds) {
  const existing = new Set(rows.map(row => row.studentId))
  const picked = new Set(studentIds)
  const additions = students
    .filter(student => picked.has(student.id) && !existing.has(student.id))
    .map(student => ({
      studentId: student.id,
      studentNo: student.studentNo,
      studentName: student.name,
      className: student.className ?? null,
      scores: {},
      ranks: {},
      totalScore: null,
      classRank: null,
      gradeRank: null
    }))
  return additions.length ? [...rows, ...additions] : rows
}

/**
 * Whether a matrix row has at least one score in the visible subject columns.
 * @param {{ scores?: Record<string, number|null> }} row
 * @param {Array<{ examId: number }>} exams
 * @returns {boolean}
 */
export function rowHasAnyScore(row, exams) {
  return exams.some(exam => {
    const value = row.scores?.[exam.examId]
    return value !== null && value !== undefined && value !== ''
  })
}

/**
 * Build the toast shown after deleting a student's scores in one session.
 * @param {{ scoreCount?: number, totalRemoved?: boolean } | null | undefined} result
 * @returns {string}
 */
export function deleteSuccessMessage(result) {
  const scoreCount = result?.scoreCount ?? 0
  const totalRemoved = Boolean(result?.totalRemoved)
  if (scoreCount > 0 && totalRemoved) {
    return `已删除 ${scoreCount} 条成绩及总分记录`
  }
  if (scoreCount > 0) {
    return `已删除 ${scoreCount} 条成绩`
  }
  return totalRemoved ? '已删除总分记录' : '没有删除任何成绩'
}
