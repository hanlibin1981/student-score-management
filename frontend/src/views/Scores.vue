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
      <el-button v-if="isAdmin" type="warning" @click="importVisible = true">
        导入成绩单图片
      </el-button>
    </div>

    <el-empty v-if="!loading && !sessions.length" description="暂无可录入的考试" />

    <el-table v-else :data="rows" stripe v-loading="loading" empty-text="暂无学生或成绩数据">
      <el-table-column prop="studentNo" label="学号" width="120" fixed />
      <el-table-column prop="studentName" label="姓名" width="120" fixed />
      <el-table-column prop="className" label="班级" width="150" fixed />
      <el-table-column v-for="exam in exams" :key="exam.examId" :label="exam.courseName"
                       min-width="160">
        <template #header>
          <div class="subject-header">
            <span>{{ exam.courseName }}</span>
            <small>{{ exam.examDate || '未设日期' }} · {{ exam.fullScore }}分</small>
          </div>
        </template>
        <template #default="{ row }">
          <el-input-number v-model="row.scores[exam.examId]" :min="0" :max="exam.fullScore"
                           :step="0.5" controls-position="right" style="width: 130px" />
          <div v-if="hasRank(row, exam.examId)" class="subject-rank">
            班 {{ formatRank(row.ranks[exam.examId].classRank) }} ·
            级 {{ formatRank(row.ranks[exam.examId].gradeRank) }}
          </div>
        </template>
      </el-table-column>
      <el-table-column label="总分" width="100">
        <template #default="{ row }">{{ row.totalScore ?? '—' }}</template>
      </el-table-column>
      <el-table-column label="班级排名" width="100">
        <template #default="{ row }">{{ formatRank(row.classRank) }}</template>
      </el-table-column>
      <el-table-column label="年级排名" width="100">
        <template #default="{ row }">{{ formatRank(row.gradeRank) }}</template>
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

  <ScoreImageImportDialog v-model="importVisible" @imported="onImported" />
</template>

<script setup>
import { computed, onMounted, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { examApi, scoreApi } from '../api'
import { deleteSuccessMessage, rowHasAnyScore, toScoreItems } from '../utils/scoreSession'
import { formatRank } from '../utils/rank'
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

const exams = computed(() => session.value.exams)
const rows = computed(() => session.value.rows)

function sessionLabel(option) {
  return option.examDate ? `${option.name}（${option.examDate}）` : option.name
}

function hasRank(row, examId) {
  const rank = row.ranks?.[examId]
  return rank && (rank.classRank !== null || rank.gradeRank !== null)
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
      rows: (data.rows ?? []).map(row => ({
        ...row,
        scores: row.scores ?? {},
        ranks: row.ranks ?? {}
      }))
    }
  } finally {
    loading.value = false
  }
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
    await loadRows()
  } finally {
    deletingStudentId.value = null
  }
}

async function save() {
  const items = toScoreItems(rows.value, exams.value)
  if (!items.length) {
    ElMessage.warning('没有可保存的成绩')
    return
  }
  saving.value = true
  try {
    await scoreApi.saveBatch(items)
    ElMessage.success(`已保存 ${items.length} 条成绩`)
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
.subject-rank {
  margin-top: 4px;
  font-size: 12px;
  color: #909399;
}
</style>
