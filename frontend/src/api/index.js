import request from './request'

export const authApi = {
  login: data => request.post('/auth/login', data),
  me: () => request.get('/auth/me'),
  changePassword: data => request.put('/auth/password', data)
}

export const studentApi = {
  page: params => request.get('/students', { params }),
  detail: id => request.get(`/students/${id}`),
  create: data => request.post('/students', data),
  update: (id, data) => request.put(`/students/${id}`, data),
  remove: id => request.delete(`/students/${id}`),
  openAccount: id => request.post(`/students/${id}/account`)
}

export const courseApi = {
  list: params => request.get('/courses', { params }),
  create: data => request.post('/courses', data),
  update: (id, data) => request.put(`/courses/${id}`, data),
  remove: id => request.delete(`/courses/${id}`)
}

export const examApi = {
  list: courseId => request.get('/exams', { params: { courseId } }),
  sessions: () => request.get('/exams/sessions'),
  sessionDetail: id => request.get(`/exams/sessions/${id}`),
  create: data => request.post('/exams', data),
  update: (id, data) => request.put(`/exams/${id}`, data),
  remove: id => request.delete(`/exams/${id}`)
}

export const scoreApi = {
  byExam: (examId, className) => request.get('/scores', { params: { examId, className } }),
  session: (sessionId, className) =>
    request.get('/scores/session', { params: { sessionId, className } }),
  saveBatch: (items, results) => request.post('/scores/batch', { items, results }),
  remove: id => request.delete(`/scores/${id}`),
  removeStudentSession: (sessionId, studentId) =>
    request.delete(`/scores/session/${sessionId}/student/${studentId}`),
  myCourses: () => request.get('/scores/my'),
  mySessions: () => request.get('/scores/my/sessions'),
  myComparison: (baseSessionId, targetSessionId) =>
    request.get('/scores/my/comparison', { params: { baseSessionId, targetSessionId } }),
  myAdvice: (baseSessionId, targetSessionId) =>
    request.post('/scores/my/advice', { baseSessionId, targetSessionId }),
  analyzeImport: (file, defaultSessionId) => {
    const form = new FormData()
    form.append('file', file)
    if (defaultSessionId) form.append('defaultSessionId', defaultSessionId)
    return request.post('/scores/import/analyze', form)
  },
  confirmImport: rows => request.post('/scores/import/confirm', { rows })
}

export const analysisApi = {
  overview: () => request.get('/analysis/overview'),
  distribution: examId => request.get('/analysis/distribution', { params: { examId } }),
  failing: (examId, threshold) => request.get('/analysis/failing', { params: { examId, threshold } }),
  courseComparison: () => request.get('/analysis/course-comparison'),
  trend: (studentId, courseId) => request.get('/analysis/trend', { params: { studentId, courseId } }),
  sessionSummary: (sessionId, className) =>
    request.get('/analysis/session-summary', { params: { sessionId, className } })
}

export const userApi = {
  page: params => request.get('/users', { params }),
  create: data => request.post('/users', data),
  setStatus: (id, enabled) => request.put(`/users/${id}/status`, { enabled }),
  resetPassword: id => request.put(`/users/${id}/password`)
}
