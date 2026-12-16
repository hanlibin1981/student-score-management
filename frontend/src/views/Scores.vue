<template>
  <el-card>
    <div class="toolbar">
      <el-select v-model="sessionId" placeholder="选择考试" style="width: 240px" @change="loadRows">
        <el-option v-for="option in sessions" :key="option.id" :label="sessionLabel(option)"
                   :value="option.id" />
      </el-select>
      <el-input v-model="className" placeholder="按班级筛选（可选）" clearable style="width: 200px"
                @keyup.enter="loadRows" />
      <el-button type="primary" @click="loadRows">刷新</el-button>
      <el-button type="success" :loading="saving" :disabled="!sessionId || !rows.length" @click="save">
        保存成绩
      </el-button>
      <el-button type="primary" plain :disabled="!sessionId" @click="openAddStudents">
        添加学生
      </el-button>
      <el-button v-if="isAdmin" type="warning" @click="importVisible = true">
        导入成绩单图片
      </el-button>
    </div>

    <el-empty v-if="!loading && !sessions.length" description="暂无可录入的考试" />

    <el-table v-else :data="rows" stripe v-loading="loading"
              empty-text="本场次暂无成绩记录，点击「添加学生」开始录入">
      <el-table-column prop="studentNo" label="学号" width="120" fixed />
      <el-table-column prop="studentName" label="姓名" width="120" fixed />
      <el-table-column prop="className" label="班级" width="150" fixed />
      <el-table-column v-for="exam in exams" :key="exam.examId" :label="exam.courseName"
                       min-width="200">
        <template #header>
          <div class="subject-header">
            <span>{{ exam.courseName }}</span>
            <small>{{ exam.examDate || '未设日期' }} · {{ exam.fullScore }}分</small>
          </div>
        </template>
        <template #default="{ row }">
          <el-input-number v-model="row.scores[exam.examId]" :min="0" :max="exam.fullScore"
                           :step="0.5" controls-position="right" style="width: 130px" />
          <div class="subject-ranks">
            <el-input-number v-model="row.ranks[exam.examId].classRank" :min="1" :step="1"
                             size="small" controls-position="right" placeholder="班排名"
                             style="width: 84px" />
            <el-input-number v-model="row.ranks[exam.examId].gradeRank" :min="1" :step="1"
                             size="small" controls-position="right" placeholder="级排名"
                             style="width: 84px" />
          </div>
        </template>
      </el-table-column>
      <el-table-column v-if="isAdmin" label="总分" width="130">
        <template #default="{ row }">
          <el-input-number v-model="row.totalScore" :min="0" :step="0.5"
                           controls-position="right" style="width: 104px" />
        </template>
      </el-table-column>
      <el-table-column v-if="isAdmin" label="班级排名" width="125">
        <template #default="{ row }">
          <el-input-number v-model="row.classRank" :min="1" :step="1"
                           controls-position="right" style="width: 100px" />
        </template>
      </el-table-column>
      <el-table-column v-if="isAdmin" label="年级排名" width="125">
        <template #default="{ row }">
          <el-input-number v-model="row.gradeRank" :min="1" :step="1"
                           controls-position="right" style="width: 100px" />
        </template>
      </el-table-column>
      <el-table-column label="操作" width="100" fixed="right">
        <template #default="{ row }">
          <el-button v-if="canDelete(row)" link type="danger"
                     :loading="deletingStudentId === row.studentId"
                     :disabled="deletingStudentId !== null"
                     @click="removeRow(row)">
            删除
          </el-button>
        </template>
      </el-table-column>
    </el-table>
  </el-card>

  <el-dialog v-model="addVisible" title="添加学生到本场次" width="520px">
    <el-select v-model="addIds" multiple filterable placeholder="搜索学号或姓名"
               style="width: 100%">
      <el-option v-for="student in addCandidates" :key="student.id"
                 :label="`${student.studentNo} ${student.name}（${student.className ?? '—'}）`"
                 :value="student.id" />
    </el-select>
    <template #footer>
      <el-button @click="addVisible = false">取消</el-button>
      <el-button type="primary" @click="confirmAddStudents">添加</el-button>
    </template>
  </el-dialog>

  <ScoreImageImportDialog v-model="importVisible" @imported="onImported" />
</template>

<script setup>
import { computed, onMounted, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { examApi, scoreApi, studentApi } from '../api'
import {
  appendStudentRows,
  deleteSuccessMessage,
  normalizeRankCells,
  rowHasAnyScore,
  toResultItems,
  toScoreItems
} from '../utils/scoreSession'
import ScoreImageImportDialog from '../components/ScoreImageImportDialog.vue'
import { useAuthStore } from '../stores/auth'

const auth = useAuthStore()
const isAdmin = computed(() => auth.role === 'ADMIN')
const importVisible = ref(false)

const sessions = ref([])
const sessionId = ref(null)
const session = ref({ sessionId: null, examName: null, exams: [], rows: [] })
const className = ref('')
const loading = ref(false)
const saving = ref(false)
const deletingStudentId = ref(null)
const addVisible = ref(false)
const addIds = ref([])
const addCandidates = ref([])

const exams = computed(() => session.value.exams)
const rows = computed(() => session.value.rows)

function sessionLabel(option) {
  return option.examDate ? `${option.name}（${option.examDate}）` : option.name
}

async function loadSessions(preferredSessionId) {
  sessions.value = await examApi.sessions()
  if (!sessions.value.length) {
    session.value = { sessionId: null, examName: null, exams: [], rows: [] }
    return
  }
  const preferred = preferredSessionId
    && sessions.value.some(option => option.id === preferredSessionId)
    ? preferredSessionId : sessions.value[0].id
  sessionId.value = preferred
  await loadRows()
}

async function onImported(sessionIds) {
  await loadSessions(sessionIds?.[0])
}

async function loadRows() {
  if (!sessionId.value) {
    session.value = { sessionId: null, examName: null, exams: [], rows: [] }
    return
  }
  loading.value = true
  try {
    const data = await scoreApi.session(sessionId.value, className.value || undefined)
    session.value = {
      sessionId: data.sessionId,
      examName: data.examName,
      exams: data.exams ?? [],
      rows: normalizeRankCells(
        (data.rows ?? []).map(row => ({
          ...row,
          scores: row.scores ?? {}
        })),
        data.exams ?? [])
    }
  } finally {
    loading.value = false
  }
}

async function openAddStudents() {
  const data = await studentApi.page({ page: 1, size: 1000 })
  const existing = new Set(rows.value.map(row => row.studentId))
  addCandidates.value = (data.list ?? []).filter(student => !existing.has(student.id))
  addIds.value = []
  addVisible.value = true
}

function confirmAddStudents() {
  if (!addIds.value.length) {
    ElMessage.warning('请选择学生')
    return
  }
  session.value = {
    ...session.value,
    rows: normalizeRankCells(
      appendStudentRows(rows.value, addCandidates.value, addIds.value),
      exams.value)
  }
  addVisible.value = false
}

function canDelete(row) {
  return rowHasAnyScore(row, exams.value) || (isAdmin.value && row.totalScore != null)
}

async function removeRow(row) {
  const message = isAdmin.value
    ? `确定删除「${row.studentName}」在「${session.value.examName}」的全部成绩吗？该学生的总分与排名记录会一并删除，且不可恢复。`
    : `确定删除「${row.studentName}」在「${session.value.examName}」由你任教科目的成绩吗？其他课程与总分记录不受影响。`
  try {
    await ElMessageBox.confirm(message, '警告', { type: 'warning' })
  } catch {
    return
  }
  deletingStudentId.value = row.studentId
  try {
    const result = await scoreApi.removeStudentSession(sessionId.value, row.studentId)
    ElMessage.success(deleteSuccessMessage(result))
    session.value = {
      ...session.value,
      rows: rows.value.filter(item => item.studentId !== row.studentId)
    }
  } finally {
    deletingStudentId.value = null
  }
}

async function save() {
  const items = toScoreItems(rows.value, exams.value)
  const results = isAdmin.value
    ? toResultItems(rows.value, session.value.sessionId)
    : []
  if (!items.length && !results.length) {
    ElMessage.warning('没有可保存的成绩')
    return
  }
  saving.value = true
  try {
    await scoreApi.saveBatch(items, results)
    ElMessage.success(results.length
      ? `已保存 ${items.length} 条成绩、${results.length} 组总分排名`
      : `已保存 ${items.length} 条成绩`)
    await loadRows()
  } finally {
    saving.value = false
  }
}

onMounted(() => loadSessions())
</script>

<style scoped>
.toolbar {
  display: flex;
  gap: 12px;
  margin-bottom: 16px;
  flex-wrap: wrap;
}
.subject-header {
  display: flex;
  flex-direction: column;
  line-height: 1.3;
}
.subject-header small {
  color: #909399;
  font-weight: 400;
}
.subject-ranks {
  display: flex;
  gap: 4px;
  margin-top: 4px;
}
</style>
