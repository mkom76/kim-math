<script setup lang="ts">
import HomeworkStatisticsPanel from '@/components/HomeworkStatisticsPanel.vue'
import { computed, onMounted, onUnmounted, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { useRouter } from 'vue-router'
import {
  guardianAPI,
  guardianAccountAPI,
  type GuardianAccountStatus,
  type GuardianStudentOverview,
  type GuardianStudentSummary,
} from '@/api/client'
import { useAuthStore } from '@/stores/auth'
import { GUARDIAN_RETENTION } from '@/consents/guardianRetention'
import GuardianPrivacyDialog from '@/components/GuardianPrivacyDialog.vue'

const router = useRouter()
const authStore = useAuthStore()
const loading = ref(true)
const detailLoading = ref(false)
const students = ref<GuardianStudentSummary[]>([])
const selectedId = ref<number>()
const overview = ref<GuardianStudentOverview>()
const accountStatus = ref<GuardianAccountStatus | null>(null)
const accountLoading = ref(false)
const activityLoading = ref(false)
const showWithdrawal = ref(false)
const accountError = ref('')
const classes = ref<GuardianStudentOverview['classes']>([])
const selectedClassId = ref<number>()
const selectedStudent = computed(() =>
  students.value.find((student) => student.id === selectedId.value),
)
const selectedClass = computed(() =>
  classes.value.find((membership) => membership.classId === selectedClassId.value),
)
let overviewRequest = 0
let accountRequest = 0

const selectStudent = async (id: number, classId?: number, userInitiated = false) => {
  if (userInitiated) void recordActivity()
  const request = ++overviewRequest
  if (selectedId.value !== id) classes.value = []
  selectedId.value = id
  selectedClassId.value = classId
  overview.value = undefined
  detailLoading.value = true
  try {
    const response = await guardianAPI.getStudentOverview(id, classId)
    if (request !== overviewRequest) return
    overview.value = response.data
    classes.value = response.data.classes
    selectedClassId.value = response.data.selectedClassId ?? undefined
  } catch {
    if (request === overviewRequest) ElMessage.error('학생 정보를 불러오지 못했습니다.')
  } finally {
    if (request === overviewRequest) detailLoading.value = false
  }
}

const selectClass = (event: Event) => {
  if (selectedId.value)
    void selectStudent(selectedId.value, Number((event.target as HTMLSelectElement).value), true)
}

onUnmounted(() => {
  overviewRequest++
  accountRequest++
})

onMounted(async () => {
  void loadAccountStatus()
  try {
    students.value = (await guardianAPI.getStudents()).data
    if (students.value[0]) await selectStudent(students.value[0].id)
  } catch {
    ElMessage.error('학생 정보를 불러오지 못했습니다.')
  } finally {
    loading.value = false
  }
})

async function loadAccountStatus() {
  const request = ++accountRequest
  accountLoading.value = true
  accountError.value = ''
  try {
    const { data } = await guardianAccountAPI.getStatus()
    if (request === accountRequest) accountStatus.value = data
  } catch {
    if (request === accountRequest) accountError.value = '계정 보유 상태를 불러오지 못했습니다.'
  } finally { if (request === accountRequest) accountLoading.value = false }
}

async function recordActivity() {
  if (activityLoading.value) return
  const request = ++accountRequest
  accountLoading.value = false
  activityLoading.value = true
  accountError.value = ''
  try {
    const { data } = await guardianAccountAPI.recordActivity()
    if (request === accountRequest) accountStatus.value = data
  } catch {
    if (request === accountRequest) accountError.value = '이용 기록을 저장하지 못했습니다. 계정 계속 이용을 다시 눌러 주세요.'
  } finally { activityLoading.value = false }
}

const logout = async () => {
  await authStore.logout()
  await router.replace('/login')
}

const afterWithdrawal = async () => {
  // The server revokes this guardian session even when another role keeps the account.
  try { await authStore.logout() } catch { await authStore.clearLocalSession() }
  finally { await router.replace('/login') }
}

const unlink = async () => {
  if (!selectedId.value) return
  const studentId = selectedId.value
  try {
    await ElMessageBox.confirm(`이 학생과의 연결을 해제할까요? ${GUARDIAN_RETENTION.unlink}`, '학생 연결 해제', {
      type: 'warning',
    })
  } catch {
    return
  }
  try {
    await guardianAPI.unlinkStudent(studentId)
  } catch {
    ElMessage.error('학생 연결을 해제하지 못했습니다.')
    return
  }
  void loadAccountStatus()
  overviewRequest++
  students.value = students.value.filter((student) => student.id !== studentId)
  selectedId.value = undefined
  selectedClassId.value = undefined
  classes.value = []
  overview.value = undefined
  detailLoading.value = false
  if (students.value[0]) await selectStudent(students.value[0].id)
}

const attendanceLabel = (status?: string) =>
  ({ PRESENT: '출석', ABSENT: '결석', LATE: '지각', EARLY_LEAVE: '조퇴', VIDEO: '영상' })[
    status || ''
  ] || '미입력'
</script>

<template>
  <main class="guardian-page" v-loading="loading">
    <header>
      <div>
        <span>GUARDIAN</span>
        <h1>학생 학습 현황</h1>
        <p>연결된 학생의 정보를 읽기 전용으로 확인합니다.</p>
      </div>
      <el-button @click="logout">로그아웃</el-button>
    </header>
    <div v-if="!loading && students.length === 0" class="empty-state">
      <el-empty description="연결된 학생이 없습니다." />
      <p>보호자 계정은 유지됩니다. 학생을 다시 연결하려면 새 초대를 받아 확인해 주세요.</p>
      <router-link to="/privacy">계정 보유 기준·삭제 요청 안내</router-link>
    </div>
    <template v-else-if="students.length > 0">
      <div class="student-tabs">
        <el-button
          v-for="student in students"
          :key="student.id"
          :type="selectedId === student.id ? 'primary' : 'default'"
          @click="selectStudent(student.id, undefined, true)"
          >{{ student.name }}</el-button
        >
      </div>
      <el-card v-if="selectedStudent" shadow="never" class="profile"
        ><div class="record-head">
          <div>
            <h2>{{ selectedStudent.name }}</h2>
            <p>{{ selectedStudent.school }} · {{ selectedStudent.grade }}</p>
            <small>{{ selectedStudent.academyName }}</small>
            <div v-if="classes.length > 0" class="class-context">
              <label :for="classes.length > 1 ? 'guardian-class' : undefined">학습 반</label
              ><select
                v-if="classes.length > 1"
                id="guardian-class"
                :value="selectedClassId"
                @change="selectClass"
              >
                <option
                  v-for="membership in classes"
                  :key="membership.classId"
                  :value="membership.classId"
                >
                  {{ membership.className }}{{ membership.status === 'COMPLETED' ? ' · 종강' : '' }}
                </option></select
              ><span v-else>{{ selectedClass?.className }}</span
              ><small v-if="selectedClass?.status === 'COMPLETED'">종강 · 조회 전용</small>
            </div>
          </div>
          <el-button type="danger" plain size="small" @click="unlink">연결 해제</el-button>
        </div></el-card
      >
      <div v-if="detailLoading" class="detail-state" role="status">
        학습 정보를 불러오는 중입니다.
      </div>
      <div v-else-if="!overview" class="detail-state">
        <p>학습 정보를 불러오지 못했습니다.</p>
        <el-button size="small" @click="selectedId && selectStudent(selectedId, selectedClassId, true)"
          >다시 시도</el-button
        >
      </div>
      <el-empty v-else-if="overview.selectedClassId == null" description="열람할 반이 없습니다." />
      <template v-else>
        <section>
          <h2>최근 수업과 피드백</h2>
          <el-empty v-if="overview.lessons.length === 0" description="기록이 없습니다." />
          <div v-else class="record-list">
            <el-card v-for="lesson in overview.lessons" :key="lesson.lessonDate" shadow="never"
              ><div class="record-head">
                <strong>{{ lesson.lessonDate }}</strong
                ><el-tag size="small">{{ attendanceLabel(lesson.attendanceStatus) }}</el-tag>
              </div>
              <p v-if="lesson.instructorFeedback">{{ lesson.instructorFeedback }}</p>
              <small v-if="lesson.announcement">공지: {{ lesson.announcement }}</small></el-card
            >
          </div>
        </section>
        <HomeworkStatisticsPanel :records="overview.homeworks" guardian />
        <section>
          <h2>최근 숙제</h2>
          <el-empty v-if="overview.homeworks.length === 0" description="기록이 없습니다." />
          <div v-else class="record-list">
            <el-card
              v-for="homework in overview.homeworks"
              :key="`${homework.title}-${homework.dueDate}`"
              shadow="never"
              ><div class="record-head">
                <strong>{{ homework.title }}</strong
                ><span>{{ homework.dueDate || '기한 없음' }}</span>
              </div>
              <p>
                완성도 {{ homework.completion ?? '미채점'
                }}<template v-if="homework.completion != null">%</template>
              </p></el-card
            >
          </div>
        </section>
        <section>
          <h2>최근 시험</h2>
          <el-empty v-if="overview.tests.length === 0" description="기록이 없습니다." />
          <div v-else class="record-list">
            <el-card
              v-for="test in overview.tests"
              :key="`${test.title}-${test.submittedAt}`"
              shadow="never"
              ><div class="record-head">
                <strong>{{ test.title }}</strong
                ><span>{{
                  test.submittedAt ? new Date(test.submittedAt).toLocaleDateString() : ''
                }}</span>
              </div>
              <p>
                {{
                  test.scoreVisible
                    ? `점수 ${test.score ?? '미채점'}`
                    : '점수는 아직 공개되지 않았습니다.'
                }}
              </p></el-card
            >
          </div>
        </section>
      </template>
    </template>
    <section class="account-settings" aria-label="보호자 계정 관리" v-loading="accountLoading">
      <h2>보호자 계정</h2>
      <p v-if="accountError" role="alert">{{ accountError }}</p>
      <template v-if="accountStatus">
        <p v-if="accountStatus.activeLinkCount > 0">학생 연결 {{ accountStatus.activeLinkCount }}건이 있어 계정을 유지합니다.</p>
        <p v-else-if="accountStatus.purgeAfter">연결과 이용이 없으면 {{ new Date(accountStatus.purgeAfter).toLocaleDateString('ko-KR') }}부터 보유기간 만료 대상입니다.</p>
        <p v-else>보유기간 기준 시각을 확인하고 있습니다. 필요한 경우 운영자에게 문의해 주세요.</p>
        <p>학생 연결 해제와 보호자 탈퇴는 다릅니다. 화면을 자동으로 불러오는 것만으로는 보유기간이 연장되지 않습니다.</p>
        <div class="account-actions">
          <el-button :disabled="activityLoading || accountLoading" :loading="activityLoading" data-test="guardian-continue" @click="recordActivity">계정 계속 이용</el-button>
          <el-button :disabled="activityLoading || accountLoading" data-test="guardian-withdraw" @click="showWithdrawal = true">보호자 탈퇴</el-button>
        </div>
      </template>
      <el-button v-if="accountError" :disabled="accountLoading" data-test="guardian-status-retry" @click="loadAccountStatus">보유 상태 다시 확인</el-button>
    </section>
    <GuardianPrivacyDialog v-model:visible="showWithdrawal" :account="accountStatus" @completed="afterWithdrawal" />
  </main>
</template>

<style scoped>
.guardian-page {
  max-width: 920px;
  min-height: 100vh;
  margin: 0 auto;
  padding: 28px 18px 60px;
}
.account-settings { margin-top: 40px; border-top: 1px solid var(--el-border-color-lighter); padding-top: 20px; }
.account-settings h2 { font-size: 16px; }
.account-settings p { color: var(--el-text-color-secondary); font-size: 13px; line-height: 1.7; }
.account-actions { display: flex; flex-wrap: wrap; gap: 8px; }
header {
  display: flex;
  justify-content: space-between;
  align-items: flex-start;
  gap: 16px;
  margin-bottom: 24px;
}
header span {
  color: #409eff;
  font-size: 12px;
  font-weight: 800;
}
h1 {
  margin: 4px 0;
}
header p,
.profile p {
  color: #606266;
}
.student-tabs {
  display: flex;
  gap: 8px;
  margin-bottom: 16px;
  overflow-x: auto;
}
.profile {
  margin-bottom: 28px;
  border-radius: 14px;
}
.profile h2,
.profile p {
  margin: 0 0 6px;
}
.class-context {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
  margin-top: 10px;
  font-size: 13px;
}
.class-context label,
.class-context small {
  color: #909399;
}
.class-context select {
  max-width: 240px;
  padding: 4px 6px;
  border: 1px solid #dcdfe6;
  border-radius: 5px;
  color: #303133;
  background: #fff;
}
.detail-state {
  padding: 24px 0;
  color: #909399;
  text-align: center;
}
.empty-state {
  color: #606266;
  font-size: 13px;
  text-align: center;
}
.empty-state p {
  margin: 0 0 8px;
}
section {
  margin-top: 26px;
}
section > h2 {
  font-size: 18px;
}
.record-list {
  display: grid;
  gap: 10px;
}
.record-head {
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 12px;
}
.record-list p {
  margin: 10px 0 0;
  line-height: 1.55;
}
.record-list small {
  display: block;
  margin-top: 8px;
  color: #909399;
}
</style>
