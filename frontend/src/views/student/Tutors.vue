<template>
  <div class="page">
    <div class="page-head">
      <div>
        <h2>导师与项目方向</h2>
        <p>宣讲与开放日阶段可先了解各实训室导师；进入「意向填报」阶段后可填报最多 3 个平行志愿。</p>
      </div>
      <el-button v-if="store.isStudent" @click="router.push('/student/interview-coach')">
        AI 面试辅导
      </el-button>
      <el-button v-if="store.isStudent" type="primary" @click="router.push('/student/application')">
        去填报志愿
      </el-button>
    </div>

    <el-alert v-if="activePhases.length" :closable="false" type="info" show-icon>
      <template #title>
        当前阶段为：
        <template v-for="(phase, index) in activePhases" :key="phase.id || phase.code + (phase.roundNo ?? '')">
          <span v-if="index > 0" class="phase-sep">；</span>
          <span class="phase-name">{{ phaseLabel(phase) }}</span>
          <span class="muted phase-window">
            {{ fmtTime(phase.startAt) }} ~ {{ fmtTime(phase.endAt) }}
          </span>
        </template>
      </template>
    </el-alert>

    <!-- 双选流程时间轴（与管理员端同一份阶段数据，只读） -->
    <SelectionTimeline
      v-if="store.isStudent"
      :phases="store.phase?.phases || []"
      :round="store.currentRound"
      compact
      class="timeline-block"
    />

    <!-- AI 实训室推荐：技能匹配 + 名额 + 竞争度 -->
    <section v-if="store.isStudent" class="ai-card">
      <div class="ai-head">
        <div class="ai-mark">AI</div>
        <div>
          <div class="ai-title">AI 实训室推荐</div>
          <div class="ai-meta">按简历与方向匹配度排序</div>
        </div>
        <span v-if="aiEngine" class="ai-badge">{{ aiEngine }}</span>
        <div class="spacer" />
        <el-button v-if="resumeUploaded" size="small" :loading="aiLoading" @click="runRecommend">
          {{ recommend ? '重新分析' : '开始分析' }}
        </el-button>
      </div>

      <!-- 没上传简历就不给匹配度：契合评分必须以简历为依据，不能只凭档案标签凭空打分 -->
      <div v-if="resumeUploaded === false" class="ai-gate">
        <el-icon class="ai-gate-icon"><Lock /></el-icon>
        <div class="ai-gate-text">
          <div class="ai-gate-title">尚未上传简历，暂不提供契合度评分</div>
          <div class="tiny">
            AI 需要读取简历中的项目经历与技能才能评估你与导师的匹配度，仅有档案信息时给出的分数没有参考价值。
          </div>
        </div>
        <el-button type="primary" size="small" @click="router.push('/student/resume')">去上传简历</el-button>
      </div>

      <p v-else-if="!recommend && !aiLoading" class="ai-desc">
        用你的简历与技能标签匹配各实训室方向，给出「冲一冲 / 稳妥 / 保底」的志愿顺序建议。结果仅供参考，最终以双选流程为准。
      </p>

      <div v-if="aiLoading" class="ai-loading">
        <span class="ai-dots"><i /><i /><i /></span>
        正在匹配方向与竞争度…
      </div>

      <div v-if="aiError" class="ai-alert">
        <el-icon class="ai-alert-icon"><WarningFilled /></el-icon>
        <div>
          <div class="ai-alert-title">{{ aiError.quota ? 'AI 额度不足，已暂停分析' : 'AI 分析失败' }}</div>
          <div class="ai-alert-sub">{{ aiError.message }}</div>
        </div>
      </div>

      <template v-if="recommend">
        <div class="ai-list" style="margin-top: 12px">
          <div v-for="item in (recommend.items || []).slice(0, 5)" :key="item.tutorId" class="ai-item">
            <div class="rec-head">
              <span class="ai-rank">{{ item.suggestedRank }}</span>
              <div class="rec-main">
                <div class="ai-item-title">
                  {{ item.tutorName }}
                  <span class="muted">· {{ item.labName }}</span>
                </div>
                <div class="ai-item-sub">{{ item.researchDirection }}</div>
              </div>
              <div class="rec-score">
                <div class="ai-score">{{ item.matchScore }}</div>
                <div class="tiny">匹配度</div>
              </div>
            </div>
            <div v-if="(item.skillHits || []).length || (item.risks || []).length" class="ai-tags">
              <span v-for="skill in item.skillHits || []" :key="skill" class="ai-tag hit">{{ skill }}</span>
              <span v-for="risk in (item.risks || []).slice(0, 1)" :key="risk" class="ai-tag risk">{{ risk }}</span>
            </div>
            <div v-if="(item.reasons || []).length" class="ai-item-sub">
              {{ (item.reasons || []).slice(0, 2).join('；') }}
            </div>
          </div>
        </div>
        <p class="ai-note">{{ recommend.summary }}</p>
      </template>
    </section>

    <!-- 实训室概览：宣讲阶段学生最关心的横向对比信息 -->
    <section class="lab-overview">
      <div class="ov-head">
        <div>
          <h3>实训室概览</h3>
          <p class="muted">六个实训室的方向、技术栈与出口各不相同，先看清差异再决定志愿顺序。</p>
        </div>
        <span class="ov-stat">{{ labStat }}</span>
      </div>

      <div class="lab-cards">
        <article
          v-for="lab in labList"
          :key="lab.id"
          class="lab-card"
          :class="{ open: isLabOpen(lab.id) }"
        >
          <header class="lab-head" @click="toggleLab(lab.id)">
            <span class="lab-code">{{ lab.code }}</span>
            <div class="lab-main">
              <div class="lab-name">{{ lab.name }}</div>
              <div class="lab-sub">
                <template v-if="lab.leaderName">负责人 {{ lab.leaderName }}</template>
                <template v-else><span class="warn">负责人待确认</span></template>
                <span class="dot">·</span>{{ lab.tutorCount }} 位导师
                <span class="dot">·</span>{{ lab.totalQuota }} 个名额
              </div>
            </div>
            <el-icon class="chev"><ArrowDown /></el-icon>
          </header>

          <p class="lab-dir">{{ lab.description }}</p>

          <div v-show="isLabOpen(lab.id)" class="lab-detail">
            <div v-for="row in detailRows(lab)" :key="row.label" class="detail-row">
              <span class="detail-label">{{ row.label }}</span>
              <span class="detail-value">{{ row.value }}</span>
            </div>
          </div>
        </article>
      </div>
    </section>

    <div class="toolbar">
      <el-radio-group v-model="activeLab" size="default">
        <el-radio-button :value="0">全部实训室</el-radio-button>
        <el-radio-button v-for="lab in labs" :key="lab.labId" :value="lab.labId">{{ lab.labName }}</el-radio-button>
      </el-radio-group>
      <span class="muted">共 {{ filtered.length }} 位导师</span>
    </div>

    <div v-loading="loading" class="tutor-grid">
      <div
        v-for="tutor in filtered"
        :key="tutor.tutorId"
        class="tutor-card clickable"
        :class="'tone-' + toneOf(tutor)"
        role="button"
        tabindex="0"
        @click="openDetail(tutor)"
        @keyup.enter="openDetail(tutor)"
      >
        <div class="tutor-head">
          <div class="avatar">{{ tutor.tutorName.slice(0, 1) }}</div>
          <div>
            <div class="tutor-name">
              {{ tutor.tutorName }}
              <span class="title-tag">{{ tutor.title }}</span>
            </div>
            <div class="tutor-meta">{{ tutor.labName }}</div>
          </div>
        </div>

        <div class="chips">
          <span class="chip">{{ tutor.researchDirection }}</span>
        </div>

        <div class="intro">{{ tutor.intro }}</div>

        <div class="quota-bar">
          <span class="quota-text">预计招收 {{ tutor.quota }} 名</span>
          <span class="detail-hint">查看技能详情 ›</span>
        </div>

        <button v-if="store.isStudent" class="ask-avatar" type="button" @click.stop="openAvatar(tutor)">
          <el-icon><ChatDotRound /></el-icon>
          <span>问问 {{ tutor.tutorName }} 老师的 AI 分身</span>
        </button>
      </div>
      <div v-if="!loading && !filtered.length" class="empty" style="grid-column: 1 / -1">暂无导师数据</div>
    </div>

    <!-- 导师详情：技能标签 + 完整介绍 + 招生信息 -->
    <el-drawer v-model="detailOpen" :with-header="false" size="440px" class="tutor-detail">
      <div v-if="detailTutor" class="detail-body">
        <header class="detail-head">
          <div class="detail-avatar" :class="'tone-' + toneOf(detailTutor)">{{ detailTutor.tutorName.slice(0, 1) }}</div>
          <div class="detail-who">
            <div class="detail-name">
              {{ detailTutor.tutorName }}
              <span class="title-tag">{{ detailTutor.title }}</span>
            </div>
            <div class="detail-meta">{{ detailTutor.labName }}</div>
          </div>
          <button class="detail-close" type="button" aria-label="关闭" @click="detailOpen = false">×</button>
        </header>

        <section class="detail-block">
          <div class="block-title">
            技能 / 技术栈
            <span class="block-count">{{ detailSkills.length }} 项</span>
          </div>
          <div class="skill-tags">
            <span v-for="skill in detailSkills" :key="skill" class="skill-tag">{{ skill }}</span>
          </div>
        </section>

        <section class="detail-block">
          <div class="block-title">导师介绍</div>
          <p class="detail-intro">{{ detailTutor.intro || '这位老师暂未填写介绍。' }}</p>
        </section>

        <section class="detail-block">
          <div class="block-title">招生信息</div>
          <div class="kv-row">
            <span>预计招收</span>
            <b>{{ detailTutor.quota }} 名</b>
          </div>
          <div class="kv-row">
            <span>所属实训室</span>
            <b>{{ detailTutor.labName }}</b>
          </div>
          <div class="kv-row">
            <span>实训室方向</span>
            <b class="kv-long">{{ detailTutor.labDescription || '—' }}</b>
          </div>
        </section>

        <footer class="detail-actions">
          <el-button @click="askFromDetail">问 AI 分身</el-button>
          <el-button type="primary" @click="goApply">去填报志愿</el-button>
        </footer>
      </div>
    </el-drawer>

    <AiAvatarDrawer v-model="avatarOpen" :tutor="avatarTutor" />
  </div>
</template>

<script setup>
import { computed, onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { api } from '../../api/index.js'
import { useUserStore } from '../../stores/user.js'
import { fmtTime, phaseLabel } from '../../utils/labels.js'
import { labTone } from '../../utils/tones.js'
import AiAvatarDrawer from '../../components/AiAvatarDrawer.vue'
import SelectionTimeline from '../../components/SelectionTimeline.vue'

const router = useRouter()
const store = useUserStore()
/** 并行阶段：同一时间窗内可能有多条，全部列出避免只看到一个；轮次阶段只取当前轮次 */
const activePhases = computed(() =>
  store.roundPhases
    .filter((phase) => phase.state === 'ACTIVE')
    .slice()
    .sort((a, b) => (a.seq || 0) - (b.seq || 0) || (a.roundNo || 0) - (b.roundNo || 0))
)
const loading = ref(false)
const tutors = ref([])
const activeLab = ref(0)

// 实训室概览（实训室级对比信息，来自 /meta/labs）
const labList = ref([])
// 允许多个实训室同时展开；点击只切换被点的那个，不影响其他
const openLabIds = ref([])

function isLabOpen(id) {
  return openLabIds.value.includes(id)
}

const recommend = ref(null)
const aiLoading = ref(false)
const aiEngine = ref('')
const aiError = ref(null)
/** null = 还没查到；false = 未上传简历（此时不给匹配度） */
const resumeUploaded = ref(null)
const avatarOpen = ref(false)
const avatarTutor = ref(null)
/** 导师分身设定（管理员在 /api/ai/personas 维护）：有则用后端文案，无则退回前端默认 */
const avatarPersonas = ref({})

const labStat = computed(() => {
  if (!labList.value.length) return ''
  const tutors = labList.value.reduce((sum, l) => sum + (l.tutorCount || 0), 0)
  const quota = labList.value.reduce((sum, l) => sum + (l.totalQuota || 0), 0)
  return `${labList.value.length} 个实训室 · ${tutors} 位导师 · ${quota} 个名额`
})

const DETAIL_FIELDS = [
  ['techBackend', '后端/工程'],
  ['techFrontend', '前端/客户端'],
  ['aiDirection', 'AI/大模型'],
  ['outputTypes', '项目产出'],
  ['achievements', '竞赛/成果'],
  ['trainingMode', '培养模式'],
  ['graduationStandard', '结业标准'],
  ['suitableFor', '适合人群']
]

function detailRows(lab) {
  return DETAIL_FIELDS.filter(([key]) => lab[key]).map(([key, label]) => ({ label, value: lab[key] }))
}

function toggleLab(id) {
  const index = openLabIds.value.indexOf(id)
  if (index >= 0) {
    openLabIds.value.splice(index, 1)
  } else {
    openLabIds.value.push(id)
  }
}

const labs = computed(() => {
  const map = new Map()
  tutors.value.forEach((tutor) => {
    if (!map.has(tutor.labId)) {
      map.set(tutor.labId, { labId: tutor.labId, labName: tutor.labName })
    }
  })
  return [...map.values()]
})

const filtered = computed(() =>
  activeLab.value === 0 ? tutors.value : tutors.value.filter((t) => t.labId === activeLab.value)
)

function toneOf(tutor) {
  return labTone(tutor.labId, tutor.labName)
}

function engineLabel(res) {
  if (!res) return ''
  if (res.placeholder) return '规则引擎预览'
  return res.provider ? `${res.provider} · ${res.model}` : String(res.model || '模型')
}

async function runRecommend() {
  // 双保险：按钮已按简历状态隐藏，这里仍拦一次，避免旧页面缓存绕过
  if (resumeUploaded.value === false) {
    aiError.value = { message: '请先上传简历，再让 AI 评估你与导师的匹配度', quota: false }
    return
  }
  aiLoading.value = true
  aiError.value = null
  try {
    const res = await api.aiRecommendations()
    recommend.value = res?.data || null
    aiEngine.value = engineLabel(res)
  } catch (error) {
    recommend.value = null
    aiError.value = { message: error.message, quota: error.code === 429 }
  } finally {
    aiLoading.value = false
  }
}

/** 简历状态决定「AI 推荐」是否可用：未上传时连评分入口都不出现 */
async function loadResumeState() {
  if (!store.isStudent) return
  try {
    const resume = await api.studentResume()
    resumeUploaded.value = Boolean(resume?.uploaded)
  } catch {
    // 查询失败按「未上传」处理：宁可少给分，也不要在没有简历时凭档案猜契合度
    resumeUploaded.value = false
  }
}

function openAvatar(tutor) {
  // 分身身份以后端 persona 为准：displayName / greeting / boundaries 都可能被管理员改过，
  // 前端硬编码会把自定义问候语覆盖掉，导致「后台配了但学生看不到」。
  const persona = avatarPersonas.value[tutor.tutorId]
  avatarTutor.value = {
    ...tutor,
    displayName: persona?.displayName || `${tutor.tutorName}老师的 AI 分身`,
    greeting:
      persona?.greeting ||
      `你好，我是${tutor.tutorName}老师的 AI 分身，可以聊聊${tutor.researchDirection}方向、项目要求与面试准备。`,
    boundaries: persona?.boundaries
  }
  avatarOpen.value = true
}

/* ---- 导师详情抽屉 ---- */
const detailOpen = ref(false)
const detailTutor = ref(null)

/** 把「Java/Spring Boot、Vue、React」这类方向串拆成技能标签 */
const detailSkills = computed(() => {
  const text = detailTutor.value?.researchDirection || ''
  return text
    .split(/[、，,]/)
    .map((s) => s.trim())
    .filter(Boolean)
})

function openDetail(tutor) {
  detailTutor.value = tutor
  detailOpen.value = true
}

function askFromDetail() {
  const tutor = detailTutor.value
  if (!tutor) return
  detailOpen.value = false
  openAvatar(tutor)
}

function goApply() {
  detailOpen.value = false
  router.push('/student/application')
}

onMounted(async () => {
  loading.value = true
  try {
    const [tutorData, labData] = await Promise.all([
      store.isStudent ? api.studentTutors() : api.allTutors(),
      api.labs()
    ])
    tutors.value = tutorData || []
    labList.value = labData || []
    // 首屏默认展开第一个实训室，其余保持收起
    if (labList.value.length) openLabIds.value = [labList.value[0].id]
  } finally {
    loading.value = false
  }
  // 分身设定单独拉取：失败只影响问候语文案，不该拖慢导师列表
  loadAvatarPersonas()
  loadResumeState()
})

async function loadAvatarPersonas() {
  if (!store.isStudent) return
  try {
    const list = await api.aiAvatars()
    const map = {}
    for (const item of list || []) {
      map[item.tutorId] = item
    }
    avatarPersonas.value = map
  } catch {
    /* 后端未返回时在 openAvatar 里退回前端默认文案 */
  }
}
</script>

<style scoped>
/* 并行阶段的名称与时间窗：用中文分号分隔，避免多项挤在一起 */
.phase-name {
  font-weight: 600;
}

.phase-window {
  margin-left: 6px;
}

.phase-sep {
  margin: 0 4px 0 6px;
  color: var(--ink-300);
}

.timeline-block {
  display: block;
  margin-bottom: 14px;
}

.quota-text {
  white-space: nowrap;
}

/* ---- 实训室概览 ---- */
.lab-overview {
  background: var(--surface);
  border: 1px solid var(--separator);
  border-radius: var(--radius-lg);
  padding: 18px 18px 14px;
}

.ov-head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 12px;
  margin-bottom: 12px;
}

.ov-head h3 {
  margin: 0 0 4px;
  font-size: 15px;
  font-weight: 600;
  color: var(--label-1);
}

.ov-head p {
  margin: 0;
  font-size: 12.5px;
  line-height: 1.6;
}

.ov-stat {
  flex: none;
  font-size: 12px;
  font-variant-numeric: tabular-nums;
  color: var(--label-2);
  background: var(--fill-2);
  border-radius: var(--radius-pill);
  padding: 5px 12px;
  white-space: nowrap;
}

.lab-cards {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(300px, 1fr));
  gap: 10px;
  /* 关键：卡片按自身内容高度排列，展开一张不会把同排其他卡片一起拉长 */
  align-items: start;
}

.lab-card {
  border: 1px solid var(--separator);
  border-radius: var(--radius-md);
  background: var(--surface-2);
  padding: 12px 14px;
  transition: border-color 0.2s var(--ease-ios), background-color 0.2s var(--ease-ios);
}

.lab-card.open {
  border-color: rgba(88, 86, 214, 0.28);
  background: var(--surface);
}

.lab-head {
  display: flex;
  align-items: center;
  gap: 10px;
  cursor: pointer;
}

.lab-code {
  flex: none;
  width: 42px;
  height: 26px;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  border-radius: var(--radius-xs);
  background: rgba(88, 86, 214, 0.1);
  color: #4b49b8;
  font-size: 12px;
  font-weight: 600;
  font-variant-numeric: tabular-nums;
}

.lab-main {
  flex: 1;
  min-width: 0;
}

.lab-name {
  font-size: 13.5px;
  font-weight: 600;
  color: var(--label-1);
}

.lab-sub {
  margin-top: 2px;
  font-size: 11.5px;
  color: var(--label-2);
}

.lab-sub .dot {
  margin: 0 5px;
  color: var(--label-3);
}

.lab-sub .warn {
  color: #b26a00;
}

.chev {
  flex: none;
  font-size: 13px;
  color: var(--label-3);
  transition: transform 0.24s var(--ease-ios);
}

.lab-card.open .chev {
  transform: rotate(180deg);
  color: #4b49b8;
}

.lab-dir {
  margin: 9px 0 0;
  font-size: 12px;
  line-height: 1.65;
  color: var(--label-2);
  padding-left: 52px;
}

.lab-detail {
  margin-top: 10px;
  padding-top: 10px;
  border-top: 1px dashed var(--separator);
  display: grid;
  gap: 7px;
}

.detail-row {
  display: grid;
  grid-template-columns: 68px 1fr;
  gap: 10px;
  font-size: 12px;
  line-height: 1.65;
}

.detail-label {
  color: var(--label-3);
  white-space: nowrap;
}

.detail-value {
  color: var(--label-2);
}

.toolbar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 16px;
  flex-wrap: wrap;
}

.title-tag {
  font-size: 11px;
  font-weight: 400;
  color: var(--label-2);
  background: var(--fill-1);
  padding: 2px 7px;
  border-radius: 6px;
  margin-left: 6px;
}

.intro {
  font-size: 12.5px;
  color: var(--label-3);
  line-height: 1.7;
  display: -webkit-box;
  -webkit-line-clamp: 2;
  -webkit-box-orient: vertical;
  overflow: hidden;
}

.ask-avatar {
  align-self: flex-start;
  display: inline-flex;
  align-items: center;
  gap: 6px;
  height: 30px;
  padding: 0 12px;
  margin-top: 2px;
  border: 1px solid var(--separator);
  border-radius: var(--radius-pill);
  background: var(--surface);
  font-family: var(--font-ios);
  font-size: 12.5px;
  color: var(--label-2);
  cursor: pointer;
  transition: color 0.2s var(--ease-ios), background-color 0.2s var(--ease-ios),
    border-color 0.2s var(--ease-ios);
}

.ask-avatar:hover {
  color: #4b49b8;
  border-color: rgba(88, 86, 214, 0.35);
  background: rgba(88, 86, 214, 0.06);
}

.spacer {
  flex: 1;
}

.rec-head {
  display: flex;
  align-items: center;
  gap: 10px;
}

.rec-main {
  flex: 1;
  min-width: 0;
}

.rec-score {
  flex: none;
  text-align: right;
  line-height: 1.2;
}

/* 窄窗口：概览卡片降为单列，避免每卡被压得过窄 */
@media (max-width: 700px) {
  .lab-cards {
    grid-template-columns: 1fr;
  }
}

/* ---- 导师卡片可点击 + 详情抽屉 ---- */
.tutor-card.clickable {
  cursor: pointer;
  transition: transform 0.18s var(--ease-ios), box-shadow 0.18s var(--ease-ios);
}

.tutor-card.clickable:hover {
  transform: translateY(-2px);
  box-shadow: 0 10px 24px rgba(0, 0, 0, 0.09);
}

.detail-hint {
  margin-left: auto;
  font-size: 11px;
  color: var(--label-3);
  white-space: nowrap;
}

.tutor-detail :deep(.el-drawer__body) {
  padding: 20px;
  display: flex;
  flex-direction: column;
}

.detail-body {
  display: flex;
  flex-direction: column;
  gap: 20px;
  min-height: 100%;
}

.detail-head {
  display: flex;
  align-items: center;
  gap: 12px;
}

.detail-avatar {
  flex: none;
  width: 46px;
  height: 46px;
  border-radius: 14px;
  display: flex;
  align-items: center;
  justify-content: center;
  font-size: 19px;
  font-weight: 600;
  background: var(--tone-soft, rgba(88, 86, 214, 0.12));
  color: var(--tone-deep, #4b49b8);
}

.detail-who {
  flex: 1;
  min-width: 0;
}

.detail-name {
  font-size: 16px;
  font-weight: 650;
  color: var(--label-1);
}

.detail-meta {
  margin-top: 2px;
  font-size: 12px;
  color: var(--label-3);
}

.detail-close {
  flex: none;
  width: 30px;
  height: 30px;
  border: none;
  border-radius: 50%;
  background: var(--fill-1);
  color: var(--label-2);
  font-size: 18px;
  line-height: 1;
  cursor: pointer;
}

.block-title {
  display: flex;
  align-items: baseline;
  gap: 8px;
  margin-bottom: 10px;
  font-size: 12.5px;
  font-weight: 650;
  color: var(--label-2);
}

.block-count {
  font-size: 11px;
  font-weight: 400;
  color: var(--label-3);
}

.skill-tags {
  display: flex;
  flex-wrap: wrap;
  gap: 7px;
}

.skill-tag {
  font-size: 12.5px;
  padding: 4px 11px;
  border-radius: var(--radius-pill);
  background: rgba(0, 122, 255, 0.1);
  color: var(--ios-blue);
}

.detail-intro {
  margin: 0;
  font-size: 13px;
  line-height: 1.8;
  color: var(--label-1);
}

.kv-row {
  display: flex;
  align-items: flex-start;
  gap: 12px;
  padding: 7px 0;
  font-size: 12.5px;
  color: var(--label-2);
  border-bottom: 1px dashed var(--separator);
}

.kv-row:last-child {
  border-bottom: none;
}

.kv-row b {
  margin-left: auto;
  max-width: 62%;
  text-align: right;
  font-weight: 600;
  color: var(--label-1);
}

.detail-actions {
  display: flex;
  gap: 10px;
  margin-top: auto;
  padding-top: 16px;
  border-top: 1px solid var(--separator);
}

.detail-actions .el-button {
  flex: 1;
  margin-left: 0;
}
</style>