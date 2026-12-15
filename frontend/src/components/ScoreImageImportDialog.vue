<template>
  <el-dialog :model-value="modelValue" title="导入成绩单图片" width="980px"
             @update:model-value="emit('update:modelValue', $event)" @closed="reset">
    <div class="toolbar">
      <el-select v-model="defaultSessionId" clearable placeholder="默认场次（可选）"
                 style="width: 240px" @change="applyDefaultSession">
        <el-option v-for="s in sessions" :key="s.id" :label="sessionLabel(s)" :value="s.id" />
      </el-select>
      <label class="upload-button" for="score-import-file">选择图片</label>
      <span class="hint">支持 JPG/PNG/WebP，单张 ≤10MB，单批 ≤20 张</span>
    </div>

    <label class="dropzone" for="score-import-file"
           @dragover.prevent @drop.prevent="onDrop">
      拖拽多张成绩单图片到这里，或点击选择
    </label>
    <input id="score-import-file" class="visually-hidden" type="file" multiple
           accept="image/jpeg,image/png,image/webp" @change="onFilesPicked" />

    <el-empty v-if="!entries.length" description="还没有选择图片" />

    <el-card v-for="entry in entries" :key="entry.id" class="entry" shadow="never">
      <template #header>
        <div class="entry-header">
          <span>{{ entry.fileName }}</span>
          <div class="entry-actions">
            <el-tag v-if="entry.status === 'analyzing'" type="warning">识别中</el-tag>
            <el-tag v-else-if="entry.status === 'ready'" type="success">待确认</el-tag>
            <el-tag v-else-if="entry.status === 'error'" type="danger">失败</el-tag>
            <el-button v-if="entry.status === 'error'" link type="primary"
                       @click="retry(entry)">重试</el-button>
            <el-button link type="danger" @click="remove(entry)">移除</el-button>
          </div>
        </div>
      </template>

      <el-alert v-if="entry.status === 'error'" :title="entry.error" type="error"
                :closable="false" show-icon />

      <template v-if="entry.result">
        <div class="row">
          <el-select v-model="entry.result.studentId" filterable remote clearable
                     :remote-method="searchStudents" :loading="studentLoading"
                     placeholder="选择学生" style="width: 240px">
            <el-option v-for="s in studentOptions" :key="s.id" :label="studentLabel(s)"
                       :value="s.id" />
          </el-select>
          <el-select v-model="entry.result.sessionId" placeholder="选择考试场次"
                     style="width: 240px" @change="onSessionChange(entry)">
            <el-option v-for="s in sessions" :key="s.id" :label="sessionLabel(s)" :value="s.id" />
          </el-select>
        </div>

        <el-table :data="entry.result.subjects" size="small" class="subjects">
          <el-table-column prop="courseName" label="科目" width="120" />
          <el-table-column label="满分" width="120">
            <template #default="{ row }">
              <el-input-number v-if="row.autoCreate" v-model="row.fullScore" :min="1" :max="300"
                               size="small" controls-position="right" style="width: 100px" />
              <span v-else>{{ row.fullScore ?? '—' }}</span>
            </template>
          </el-table-column>
          <el-table-column label="分数" width="140">
            <template #default="{ row }">
              <el-input-number v-model="row.score" :min="0" :max="row.fullScore ?? 100"
                               :step="0.5" :disabled="!row.matched && !row.autoCreate"
                               controls-position="right" />
            </template>
          </el-table-column>
          <el-table-column label="班级排名" width="120">
            <template #default="{ row }">
              <el-input-number v-model="row.classRank" :min="0"
                               :disabled="!row.matched && !row.autoCreate"
                               controls-position="right" />
            </template>
          </el-table-column>
          <el-table-column label="年级排名" width="120">
            <template #default="{ row }">
              <el-input-number v-model="row.gradeRank" :min="0"
                               :disabled="!row.matched && !row.autoCreate"
                               controls-position="right" />
            </template>
          </el-table-column>
          <el-table-column label="状态" width="110">
            <template #default="{ row }">
              <el-tag :type="row.matched ? 'success' : (row.autoCreate ? 'warning' : 'danger')">
                {{ row.matched ? '匹配' : (row.autoCreate ? '将自动创建' : '未匹配') }}
              </el-tag>
            </template>
          </el-table-column>
        </el-table>

        <div class="row">
          <span>总分</span>
          <el-input-number v-model="entry.result.totalScore" :step="0.5" />
          <span>班级排名</span>
          <el-input-number v-model="entry.result.classRank" :min="0" />
          <span>年级排名</span>
          <el-input-number v-model="entry.result.gradeRank" :min="0" />
        </div>

        <el-alert v-for="(warning, index) in entry.result.warnings" :key="index"
                  :title="warning" type="warning" :closable="false" show-icon />
      </template>
    </el-card>

    <template #footer>
      <el-button @click="emit('update:modelValue', false)">取消</el-button>
      <el-button type="primary" :loading="confirming" :disabled="!canConfirm"
                 @click="confirm">确认导入</el-button>
    </template>
  </el-dialog>
</template>

<script setup>
import { computed, reactive, ref, watch } from 'vue'
import { ElMessage } from 'element-plus'
import { examApi, scoreApi, studentApi } from '../api'
import { buildConfirmRows, remapSubjects, validateResult } from '../utils/scoreImport'

const props = defineProps({ modelValue: Boolean })
const emit = defineEmits(['update:modelValue', 'imported'])

const sessions = ref([])
const defaultSessionId = ref(null)
const entries = ref([])
const confirming = ref(false)
const studentOptions = ref([])
const studentLoading = ref(false)
const sessionCache = new Map()
const queue = []
let running = 0

const analyzing = computed(() => entries.value.some(entry => entry.status === 'analyzing'))
const readyEntries = computed(() => entries.value.filter(entry => entry.status === 'ready'))
const canConfirm = computed(() => readyEntries.value.length > 0 && !analyzing.value && !confirming.value)

function sessionLabel(session) {
  return session.examDate ? `${session.name}（${session.examDate}）` : session.name
}

function studentLabel(student) {
  return student.studentNo ? `${student.name}（${student.studentNo}）` : student.name
}

async function loadSessions() {
  sessions.value = await examApi.sessions()
}

async function searchStudents(query) {
  studentLoading.value = true
  try {
    const data = await studentApi.page({ keyword: query || '', page: 1, size: 20 })
    studentOptions.value = data.list
  } finally {
    studentLoading.value = false
  }
}

function ensureStudentOption(result) {
  if (result.studentId && !studentOptions.value.some(item => item.id === result.studentId)) {
    studentOptions.value = [
      { id: result.studentId, name: result.studentName, studentNo: '' },
      ...studentOptions.value
    ]
  }
}

function onFilesPicked(event) {
  addFiles(Array.from(event.target.files || []))
  event.target.value = ''
}

function onDrop(event) {
  addFiles(Array.from(event.dataTransfer.files || []))
}

function addFiles(files) {
  const remaining = 20 - entries.value.length
  if (remaining <= 0) {
    ElMessage.warning('单批最多 20 张图片')
    return
  }
  const accepted = files.slice(0, remaining)
  if (files.length > remaining) {
    ElMessage.warning('单批最多 20 张图片，已忽略多余文件')
  }
  for (const file of accepted) {
    if (!['image/jpeg', 'image/png', 'image/webp'].includes(file.type)) {
      ElMessage.warning(`${file.name}：仅支持 JPG/PNG/WebP`)
      continue
    }
    if (file.size > 10 * 1024 * 1024) {
      ElMessage.warning(`${file.name}：图片不能超过 10MB`)
      continue
    }
    const entry = reactive({
      id: `${Date.now()}-${Math.random()}`,
      file,
      fileName: file.name,
      status: 'analyzing',
      result: null,
      error: ''
    })
    entries.value.push(entry)
    enqueue(entry)
  }
}

function enqueue(entry) {
  queue.push(entry)
  pump()
}

function pump() {
  while (running < 3 && queue.length) {
    const entry = queue.shift()
    running++
    analyze(entry).finally(() => {
      running--
      pump()
    })
  }
}

async function analyze(entry) {
  entry.status = 'analyzing'
  entry.error = ''
  try {
    const result = await scoreApi.analyzeImport(entry.file, defaultSessionId.value || undefined)
    if (!result.success) {
      entry.status = 'error'
      entry.error = result.error || '识别失败'
      return
    }
    entry.result = result
    ensureStudentOption(result)
    if (!result.sessionId && defaultSessionId.value) {
      const detail = await loadSessionDetail(defaultSessionId.value)
      if (detail) entry.result = remapSubjects(result, detail)
    }
    entry.status = 'ready'
  } catch (error) {
    entry.status = 'error'
    entry.error = '识别请求失败，请重试'
  }
}

async function loadSessionDetail(sessionId) {
  if (!sessionId) return null
  if (!sessionCache.has(sessionId)) {
    sessionCache.set(sessionId, examApi.sessionDetail(sessionId))
  }
  try {
    return await sessionCache.get(sessionId)
  } catch (error) {
    sessionCache.delete(sessionId)
    throw error
  }
}

async function onSessionChange(entry) {
  if (!entry.result?.sessionId) return
  try {
    const detail = await loadSessionDetail(entry.result.sessionId)
    if (detail) entry.result = remapSubjects(entry.result, detail)
  } catch (error) {
    ElMessage.error('场次详情加载失败')
  }
}

async function applyDefaultSession() {
  if (!defaultSessionId.value) return
  const detail = await loadSessionDetail(defaultSessionId.value)
  if (!detail) return
  entries.value.forEach(entry => {
    if (entry.status === 'ready' && !entry.result.sessionId) {
      entry.result = remapSubjects(entry.result, detail)
    }
  })
}

function retry(entry) {
  entry.status = 'analyzing'
  enqueue(entry)
}

function remove(entry) {
  const index = queue.indexOf(entry)
  if (index >= 0) queue.splice(index, 1)
  entries.value = entries.value.filter(item => item.id !== entry.id)
}

async function confirm() {
  if (!readyEntries.value.length) {
    ElMessage.warning('没有可导入的图片')
    return
  }
  for (const entry of readyEntries.value) {
    const errors = validateResult(entry.result)
    if (errors.length) {
      ElMessage.warning(`${entry.fileName}：${errors[0]}`)
      return
    }
  }
  const rows = buildConfirmRows(readyEntries.value.map(entry => entry.result))
  if (!rows.length) {
    ElMessage.warning('没有可导入的成绩')
    return
  }
  confirming.value = true
  try {
    const result = await scoreApi.confirmImport(rows)
    const created = result.createdCourses || result.createdExams
      ? `，新增 ${result.createdCourses} 个科目、${result.createdExams} 场考试`
      : ''
    ElMessage.success(
      `已导入 ${result.importedRows} 名学生、${result.importedScores} 条成绩${created}`)
    emit('imported', result.sessionIds)
    emit('update:modelValue', false)
  } finally {
    confirming.value = false
  }
}

function reset() {
  entries.value = []
  queue.length = 0
  studentOptions.value = []
}

watch(() => props.modelValue, async visible => {
  if (visible) {
    await loadSessions()
    await searchStudents('')
  }
})
</script>

<style scoped>
.toolbar { display: flex; align-items: center; gap: 12px; flex-wrap: wrap; margin-bottom: 12px; }
.hint { color: #909399; font-size: 12px; }
.upload-button {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  height: 32px;
  padding: 0 15px;
  border-radius: var(--el-border-radius-base);
  background: var(--el-color-primary);
  color: #fff;
  font-size: var(--el-font-size-base);
  cursor: pointer;
  user-select: none;
}
.upload-button:hover { background: var(--el-color-primary-light-3); }
.visually-hidden {
  position: absolute;
  width: 1px;
  height: 1px;
  padding: 0;
  margin: -1px;
  overflow: hidden;
  clip: rect(0, 0, 0, 0);
  white-space: nowrap;
  border: 0;
}
.dropzone { display: block; border: 1px dashed #c0c4cc; border-radius: 8px; padding: 24px;
  text-align: center; color: #909399; cursor: pointer; margin-bottom: 16px; }
.entry { margin-bottom: 16px; }
.entry-header { display: flex; justify-content: space-between; align-items: center; }
.entry-actions { display: flex; align-items: center; gap: 8px; }
.row { display: flex; align-items: center; gap: 12px; flex-wrap: wrap; margin: 12px 0; }
.subjects { margin-top: 12px; }
</style>
