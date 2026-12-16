<template>
  <div>
    <el-row :gutter="16" justify="center">
      <el-col :span="8">
        <el-card>
          <div class="stat"><span>已修课程</span><strong>{{ totals.length }}</strong></div>
        </el-card>
      </el-col>
      <el-col :span="8">
        <el-card>
          <div class="stat"><span>平均原始分</span><strong>{{ average }}</strong></div>
        </el-card>
      </el-col>
    </el-row>

    <el-card class="block">
      <template #header>课程总评与排名</template>
      <div class="section-table-wrap section-table-wrap--narrow">
        <el-table :data="totals" stripe>
          <el-table-column prop="courseName" label="课程" width="120" />
          <el-table-column prop="totalScore" label="总评（原始分平均）" min-width="160" />
          <el-table-column label="排名" min-width="160">
            <template #default="{ row }">{{ row.rank }} / {{ row.studentCount }}</template>
          </el-table-column>
        </el-table>
      </div>
      <div class="table-note">总评 = 该课程历次考试原始分的算术平均（不按满分折算）</div>
    </el-card>

    <el-card v-if="sessions.length" class="block">
      <template #header>
        <div class="card-header">
          <span>考试总分与排名</span>
          <el-select v-model="selectedSessionId" style="width: 240px">
            <el-option v-for="s in sessions" :key="s.sessionId"
                       :label="sessionLabel(s)" :value="s.sessionId" />
          </el-select>
        </div>
      </template>

      <el-row v-if="selectedSession" :gutter="16" justify="center">
        <el-col :span="8">
          <div class="stat">
            <span>总分</span>
            <strong>{{ selectedSession.totalScore ?? '—' }}</strong>
          </div>
        </el-col>
        <el-col :span="8">
          <div class="stat">
            <span>班级排名</span>
            <strong>{{ formatRank(selectedSession.classRank) }}</strong>
          </div>
        </el-col>
        <el-col :span="8">
          <div class="stat">
            <span>年级排名</span>
            <strong>{{ formatRank(selectedSession.gradeRank) }}</strong>
          </div>
        </el-col>
      </el-row>

      <div class="section-table-wrap">
        <el-table :data="selectedSession?.subjects ?? []" stripe class="subject-table">
          <el-table-column prop="courseName" label="科目" width="100" />
          <el-table-column prop="score" label="得分" min-width="100" />
          <el-table-column label="班级排名" min-width="110">
            <template #default="{ row }">{{ formatRank(row.classRank) }}</template>
          </el-table-column>
          <el-table-column label="年级排名" min-width="110">
            <template #default="{ row }">{{ formatRank(row.gradeRank) }}</template>
          </el-table-column>
          <el-table-column prop="fullScore" label="满分" min-width="100" />
        </el-table>
      </div>
    </el-card>

    <el-card v-if="sessions.length >= 2" class="block">
      <template #header>
        <div class="card-header">
          <span>两次考试对比</span>
          <div class="compare-controls">
            <el-select v-model="baseSessionId" style="width: 210px" @change="loadComparison">
              <el-option v-for="s in sessions" :key="s.sessionId" :label="sessionLabel(s)"
                         :value="s.sessionId" :disabled="s.sessionId === targetSessionId" />
            </el-select>
            <el-button circle @click="swap" title="交换">⇄</el-button>
            <el-select v-model="targetSessionId" style="width: 210px" @change="loadComparison">
              <el-option v-for="s in sessions" :key="s.sessionId" :label="sessionLabel(s)"
                         :value="s.sessionId" :disabled="s.sessionId === baseSessionId" />
            </el-select>
          </div>
        </div>
      </template>

      <template v-if="comparison">
        <el-row :gutter="16" justify="center">
          <el-col :span="8">
            <div class="stat">
              <span>总分变化</span>
              <strong :class="deltaClass(comparison.totalDelta)">
                {{ formatDelta(comparison.totalDelta) }}
              </strong>
            </div>
          </el-col>
          <el-col :span="8">
            <div class="stat">
              <span>班级排名变化</span>
              <strong :class="deltaClass(comparison.classRankDelta)">
                {{ formatRankDelta(comparison.classRankDelta) }}
              </strong>
            </div>
          </el-col>
          <el-col :span="8">
            <div class="stat">
              <span>年级排名变化</span>
              <strong :class="deltaClass(comparison.gradeRankDelta)">
                {{ formatRankDelta(comparison.gradeRankDelta) }}
              </strong>
            </div>
          </el-col>
        </el-row>

        <BaseChart :option="comparisonChart" height="340px" />

        <div class="section-table-wrap">
          <el-table :data="comparison.subjects" stripe class="subject-table">
            <el-table-column prop="courseName" label="科目" width="100" />
            <el-table-column label="基准" min-width="140">
              <template #default="{ row }">
                {{ row.baseScore ?? '—' }}
                <span class="muted">({{ row.baseRate ?? '—' }}%)</span>
              </template>
            </el-table-column>
            <el-table-column label="对比" min-width="140">
              <template #default="{ row }">
                {{ row.targetScore ?? '—' }}
                <span class="muted">({{ row.targetRate ?? '—' }}%)</span>
              </template>
            </el-table-column>
            <el-table-column label="得分率变化" min-width="110">
              <template #default="{ row }">
                <span :class="deltaClass(row.rateDelta)">{{ formatDelta(row.rateDelta) }}</span>
              </template>
            </el-table-column>
            <el-table-column label="班级排名变化" min-width="120">
              <template #default="{ row }">{{ formatRankDelta(row.classRankDelta) }}</template>
            </el-table-column>
            <el-table-column label="年级排名变化" min-width="120">
              <template #default="{ row }">{{ formatRankDelta(row.gradeRankDelta) }}</template>
            </el-table-column>
          </el-table>
        </div>

        <div class="advice">
          <div class="advice-header">
            <span>学习建议</span>
            <el-button type="primary" :loading="adviceLoading" @click="generateAdvice">
              生成 AI 建议
            </el-button>
          </div>
          <template v-if="advice">
            <el-tag :type="advice.source === 'AI' ? 'success' : 'info'" size="small">
              {{ advice.source === 'AI' ? 'AI 生成' : '规则生成' }}
            </el-tag>
            <el-alert v-if="advice.note" :title="advice.note" type="info"
                      :closable="false" show-icon class="advice-note" />
            <ol class="advice-list">
              <li v-for="(item, index) in advice.suggestions" :key="index">{{ item }}</li>
            </ol>
          </template>
        </div>
      </template>
    </el-card>

    <el-card class="block">
      <template #header>
        <div class="card-header">
          <span>历次考试趋势</span>
          <el-select v-model="courseId" style="width: 200px" @change="loadTrend">
            <el-option v-for="c in totals" :key="c.courseId" :label="c.courseName"
                       :value="c.courseId" />
          </el-select>
        </div>
      </template>
      <BaseChart :option="trendOption" height="340px" />
    </el-card>
  </div>
</template>

<script setup>
import { computed, onMounted, ref } from 'vue'
import { analysisApi, scoreApi } from '../api'
import BaseChart from '../components/BaseChart.vue'
import { formatRank } from '../utils/rank'
import { deltaClass, formatDelta, formatRankDelta } from '../utils/comparison'

const totals = ref([])
const sessions = ref([])
const selectedSessionId = ref(null)
const courseId = ref(null)
const trend = ref([])
const baseSessionId = ref(null)
const targetSessionId = ref(null)
const comparison = ref(null)
const advice = ref(null)
const adviceLoading = ref(false)

const average = computed(() => {
  if (!totals.value.length) return '0.0'
  const sum = totals.value.reduce((acc, item) => acc + Number(item.totalScore || 0), 0)
  return (sum / totals.value.length).toFixed(1)
})

const selectedSession = computed(
  () => sessions.value.find(item => item.sessionId === selectedSessionId.value) ?? null
)

function sessionLabel(session) {
  return session.examDate ? `${session.examName}（${session.examDate}）` : session.examName
}

const trendOption = computed(() => ({
  tooltip: { trigger: 'axis' },
  xAxis: { type: 'category', data: trend.value.map(item => item.examName) },
  yAxis: { type: 'value', name: '折算分', min: 0, max: 100 },
  series: [{
    type: 'line',
    smooth: true,
    areaStyle: {},
    data: trend.value.map(item => item.percent)
  }]
}))

const comparisonChart = computed(() => {
  const subjects = comparison.value?.subjects ?? []
  return {
    tooltip: { trigger: 'axis' },
    legend: { data: ['基准', '对比'] },
    xAxis: { type: 'category', data: subjects.map(item => item.courseName) },
    yAxis: { type: 'value', name: '得分率(%)', min: 0, max: 100 },
    series: [
      { name: '基准', type: 'bar', data: subjects.map(item => item.baseRate) },
      { name: '对比', type: 'bar', data: subjects.map(item => item.targetRate) }
    ]
  }
})

async function loadComparison() {
  if (!baseSessionId.value || !targetSessionId.value
      || baseSessionId.value === targetSessionId.value) {
    comparison.value = null
    return
  }
  comparison.value = await scoreApi.myComparison(baseSessionId.value, targetSessionId.value)
  advice.value = null
}

function swap() {
  const current = baseSessionId.value
  baseSessionId.value = targetSessionId.value
  targetSessionId.value = current
  loadComparison()
}

async function generateAdvice() {
  if (!comparison.value) return
  adviceLoading.value = true
  try {
    advice.value = await scoreApi.myAdvice(baseSessionId.value, targetSessionId.value)
  } finally {
    adviceLoading.value = false
  }
}

async function loadTrend() {
  trend.value = courseId.value ? await analysisApi.trend(undefined, courseId.value) : []
}

onMounted(async () => {
  totals.value = await scoreApi.myCourses()
  sessions.value = await scoreApi.mySessions()
  selectedSessionId.value = sessions.value[0]?.sessionId ?? null
  if (sessions.value.length >= 2) {
    baseSessionId.value = sessions.value[1].sessionId
    targetSessionId.value = sessions.value[0].sessionId
    await loadComparison()
  }
  if (totals.value.length) {
    courseId.value = totals.value[0].courseId
    await loadTrend()
  }
})
</script>

<style scoped>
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
.block {
  margin-top: 16px;
}
.card-header {
  display: flex;
  justify-content: space-between;
  align-items: center;
}
.subject-table {
  margin-top: 16px;
}
.section-table-wrap {
  width: 80%;
  margin: 0 auto;
}
.section-table-wrap.section-table-wrap--narrow {
  width: 60%;
}
.table-note {
  margin-top: 8px;
  color: #909399;
  font-size: 12px;
  text-align: center;
}
.compare-controls {
  display: flex;
  align-items: center;
  gap: 8px;
}
.muted {
  color: #909399;
  font-size: 12px;
}
.advice {
  margin-top: 20px;
}
.advice-header {
  display: flex;
  justify-content: space-between;
  align-items: center;
  margin-bottom: 12px;
}
.advice-note {
  margin-top: 12px;
}
.advice-list {
  margin: 12px 0 0 20px;
  padding: 0;
  color: #303133;
  line-height: 1.8;
}
.up {
  color: #67c23a;
}
.down {
  color: #f56c6c;
}
.flat {
  color: #909399;
}
</style>
