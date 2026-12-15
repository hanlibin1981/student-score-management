<template>
  <el-card>
    <el-tabs v-model="tab">
      <el-tab-pane label="分数段分布" name="distribution">
        <div class="toolbar">
          <el-select v-model="courseId" placeholder="课程" style="width: 200px" @change="loadExams">
            <el-option v-for="c in courses" :key="c.id" :label="c.name" :value="c.id" />
          </el-select>
          <el-select v-model="examId" placeholder="考试" style="width: 200px" @change="loadDistribution">
            <el-option v-for="e in exams" :key="e.id" :label="e.name" :value="e.id" />
          </el-select>
        </div>
        <BaseChart :option="distributionOption" height="360px" />
      </el-tab-pane>

      <el-tab-pane label="课程对比" name="comparison">
        <BaseChart :option="comparisonOption" height="360px" />
        <el-table :data="comparison" stripe class="table">
          <el-table-column prop="courseName" label="课程" />
          <el-table-column prop="avgScore" label="平均分" width="140" />
          <el-table-column prop="passRate" label="及格率(%)" width="140" />
        </el-table>
      </el-tab-pane>

      <el-tab-pane label="不及格预警" name="failing">
        <div class="toolbar">
          <el-select v-model="courseId" placeholder="课程" style="width: 200px" @change="loadExams">
            <el-option v-for="c in courses" :key="c.id" :label="c.name" :value="c.id" />
          </el-select>
          <el-select v-model="examId" placeholder="考试" style="width: 200px">
            <el-option v-for="e in exams" :key="e.id" :label="e.name" :value="e.id" />
          </el-select>
          <el-input-number v-model="threshold" :min="0" :max="100" :step="5" />
          <el-button type="primary" @click="loadFailing">查询</el-button>
        </div>
        <el-table :data="failing" stripe>
          <el-table-column prop="studentNo" label="学号" width="140" />
          <el-table-column prop="name" label="姓名" width="140" />
          <el-table-column prop="score" label="原始分" width="120" />
          <el-table-column prop="fullScore" label="满分" width="100" />
          <el-table-column label="折算分" width="120">
            <template #default="{ row }">
              {{ (Number(row.score) * 100 / Number(row.fullScore)).toFixed(1) }}
            </template>
          </el-table-column>
        </el-table>
      </el-tab-pane>

      <el-tab-pane v-if="isAdmin" label="总分与排名" name="summary">
        <div class="toolbar">
          <el-select v-model="summarySessionId" placeholder="考试场次" style="width: 240px"
                     @change="loadSummary">
            <el-option v-for="s in summarySessions" :key="s.id"
                       :label="sessionLabel(s)" :value="s.id" />
          </el-select>
          <el-input v-model="summaryClassName" placeholder="按班级筛选（可选）" clearable
                    style="width: 200px" @keyup.enter="loadSummary" />
          <el-button type="primary" @click="loadSummary">查询</el-button>
        </div>

        <el-row v-if="summary" :gutter="16" justify="center">
          <el-col :span="6">
            <div class="stat">
              <span>参考人数</span><strong>{{ summary.stats.studentCount }}</strong>
            </div>
          </el-col>
          <el-col :span="6">
            <div class="stat">
              <span>平均总分</span><strong>{{ summary.stats.avgTotal ?? '—' }}</strong>
            </div>
          </el-col>
          <el-col :span="6">
            <div class="stat">
              <span>最高总分</span><strong>{{ summary.stats.maxTotal ?? '—' }}</strong>
            </div>
          </el-col>
          <el-col :span="6">
            <div class="stat">
              <span>最低总分</span><strong>{{ summary.stats.minTotal ?? '—' }}</strong>
            </div>
          </el-col>
        </el-row>

        <el-table :data="summary?.rows ?? []" stripe class="table">
          <el-table-column prop="studentNo" label="学号" width="140" />
          <el-table-column prop="name" label="姓名" width="120" />
          <el-table-column prop="className" label="班级" width="150" />
          <el-table-column prop="totalScore" label="总分" width="110" />
          <el-table-column label="班级排名" width="110">
            <template #default="{ row }">{{ formatRank(row.classRank) }}</template>
          </el-table-column>
          <el-table-column label="年级排名" width="110">
            <template #default="{ row }">{{ formatRank(row.gradeRank) }}</template>
          </el-table-column>
        </el-table>
      </el-tab-pane>
    </el-tabs>
  </el-card>
</template>

<script setup>
import { computed, onMounted, ref, watch } from 'vue'
import { analysisApi, courseApi, examApi } from '../api'
import BaseChart from '../components/BaseChart.vue'
import { useAuthStore } from '../stores/auth'
import { formatRank } from '../utils/rank'

const auth = useAuthStore()
const isAdmin = computed(() => auth.role === 'ADMIN')

const tab = ref('distribution')
const courses = ref([])
const exams = ref([])
const courseId = ref(null)
const examId = ref(null)
const distribution = ref([])
const comparison = ref([])
const failing = ref([])
const threshold = ref(60)

const summarySessions = ref([])
const summarySessionId = ref(null)
const summaryClassName = ref('')
const summary = ref(null)

const distributionOption = computed(() => ({
  tooltip: { trigger: 'axis' },
  xAxis: { type: 'category', data: distribution.value.map(item => item.name) },
  yAxis: { type: 'value', name: '人数', minInterval: 1 },
  series: [{
    type: 'bar',
    barWidth: '50%',
    data: distribution.value.map(item => item.count)
  }]
}))

const comparisonOption = computed(() => ({
  tooltip: { trigger: 'axis' },
  legend: { data: ['平均分', '及格率'] },
  xAxis: { type: 'category', data: comparison.value.map(item => item.courseName) },
  yAxis: [
    { type: 'value', name: '平均分', max: 100 },
    { type: 'value', name: '及格率(%)', max: 100 }
  ],
  series: [
    { name: '平均分', type: 'bar', data: comparison.value.map(item => item.avgScore) },
    { name: '及格率', type: 'line', yAxisIndex: 1, data: comparison.value.map(item => item.passRate) }
  ]
}))

function sessionLabel(session) {
  return session.examDate ? `${session.name}（${session.examDate}）` : session.name
}

async function loadExams() {
  exams.value = await examApi.list(courseId.value)
  examId.value = exams.value[0]?.id ?? null
  await loadDistribution()
}

async function loadDistribution() {
  distribution.value = examId.value ? await analysisApi.distribution(examId.value) : []
}

async function loadFailing() {
  if (!examId.value) return
  failing.value = await analysisApi.failing(examId.value, threshold.value)
}

async function loadSummarySessions() {
  summarySessions.value = await examApi.sessions()
  summarySessionId.value = summarySessions.value[0]?.id ?? null
  await loadSummary()
}

async function loadSummary() {
  if (!summarySessionId.value) {
    summary.value = null
    return
  }
  summary.value = await analysisApi.sessionSummary(
    summarySessionId.value, summaryClassName.value || undefined
  )
}

watch(tab, async value => {
  if (value === 'failing') {
    await loadFailing()
  } else if (value === 'distribution') {
    await loadDistribution()
  } else if (value === 'summary') {
    await loadSummary()
  }
})

onMounted(async () => {
  comparison.value = await analysisApi.courseComparison()
  courses.value = await courseApi.list()
  if (courses.value.length) {
    courseId.value = courses.value[0].id
    await loadExams()
  }
  if (isAdmin.value) {
    await loadSummarySessions()
  }
})
</script>

<style scoped>
.toolbar {
  display: flex;
  gap: 12px;
  margin-bottom: 16px;
  flex-wrap: wrap;
}
.table {
  margin-top: 16px;
}
.stat {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 8px;
  text-align: center;
}
.stat span {
  color: #909399;
  font-size: 14px;
}
.stat strong {
  font-size: 28px;
  color: #303133;
}
</style>
