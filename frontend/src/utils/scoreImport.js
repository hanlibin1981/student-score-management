const COURSE_ALIASES = {
  '政治': '思想政治',
  '思政': '思想政治'
}

/**
 * @param {string|null|undefined} name
 * @returns {string}
 */
export function normalizeCourseName(name) {
  if (!name) return ''
  const base = String(name)
    .replace(/[（(].*?[）)]/g, '')
    .replace(/得分/g, '')
    .replace(/^[-－]+|[-－]+$/g, '')
    .replace(/\s+/g, '')
    .trim()
  return COURSE_ALIASES[base] ?? base
}

/**
 * @param {object} result
 * @param {object} sessionDetail
 * @returns {object}
 */
export function remapSubjects(result, sessionDetail) {
  const exams = sessionDetail?.exams ?? []
  const byName = new Map(exams.map(exam => [normalizeCourseName(exam.courseName), exam]))
  return {
    ...result,
    sessionId: sessionDetail?.id ?? null,
    sessionName: sessionDetail?.name ?? null,
    subjects: (result.subjects ?? []).map(subject => {
      const exam = byName.get(normalizeCourseName(subject.courseName))
      return exam
        ? {
            ...subject,
            matched: true,
            autoCreate: false,
            courseId: exam.courseId,
            examId: exam.examId,
            fullScore: exam.fullScore
          }
        : {
            ...subject,
            matched: false,
            autoCreate: true,
            examId: null,
            courseId: subject.courseId ?? null,
            fullScore: subject.fullScore ?? 100
          }
    })
  }
}

/**
 * @param {object} result
 * @returns {string[]}
 */
export function validateResult(result) {
  const errors = []
  if (!result || result.success === false) {
    errors.push(result?.error || '图片识别失败')
    return errors
  }
  if (!result.studentId) errors.push('请选择学生')
  if (!result.sessionId) errors.push('请选择考试场次')
  const subjects = (result.subjects ?? [])
    .filter(subject => subject.matched || subject.autoCreate)
  if (!subjects.length) errors.push('没有可导入的科目')
  for (const subject of subjects) {
    if (subject.autoCreate && !subject.courseId && !subject.courseName) {
      errors.push('缺少科目名称')
    }
    if (subject.autoCreate && (!subject.fullScore || Number(subject.fullScore) <= 0)) {
      errors.push(`请填写${subject.courseName || '科目'}满分`)
    }
    if (subject.score === null || subject.score === undefined || subject.score === '') {
      errors.push(`请填写${subject.courseName}分数`)
    } else if (Number(subject.score) < 0 || Number(subject.score) > Number(subject.fullScore)) {
      errors.push(`${subject.courseName}分数超出满分`)
    }
  }
  return errors
}

/**
 * @param {object[]} results
 * @returns {object[]}
 */
export function buildConfirmRows(results) {
  return results
    .filter(result => result?.success && result.studentId && result.sessionId)
    .map(result => {
      const subjects = (result.subjects ?? [])
        .filter(subject => (subject.matched || subject.autoCreate)
          && subject.score !== null && subject.score !== undefined && subject.score !== '')
        .map(subject => ({
          courseId: subject.courseId ?? null,
          courseName: subject.courseId ? null : subject.courseName,
          score: Number(subject.score),
          fullScore: subject.fullScore ?? null,
          classRank: subject.classRank ?? null,
          gradeRank: subject.gradeRank ?? null
        }))
      const sum = subjects.reduce((acc, subject) => acc + subject.score, 0)
      const totalScore = result.totalScore ?? (subjects.length ? Number(sum.toFixed(1)) : null)
      return {
        sessionId: result.sessionId,
        studentId: result.studentId,
        subjects,
        totalScore,
        classRank: result.classRank ?? null,
        gradeRank: result.gradeRank ?? null
      }
    })
}
