<script setup lang="ts">
import { computed, onMounted, onUnmounted, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { useRouter } from 'vue-router'
import {
  guardianAPI,
  type GuardianStudentOverview,
  type GuardianStudentSummary,
} from '@/api/client'
import { useAuthStore } from '@/stores/auth'
import { GUARDIAN_RETENTION } from '@/consents/guardianRetention'

const router = useRouter()
const authStore = useAuthStore()
const loading = ref(true)
const detailLoading = ref(false)
const students = ref<GuardianStudentSummary[]>([])
const selectedId = ref<number>()
const overview = ref<GuardianStudentOverview>()
const classes = ref<GuardianStudentOverview['classes']>([])
const selectedClassId = ref<number>()
const selectedStudent = computed(() =>
  students.value.find((student) => student.id === selectedId.value),
)
const selectedClass = computed(() =>
  classes.value.find((membership) => membership.classId === selectedClassId.value),
)
let overviewRequest = 0

const selectStudent = async (id: number, classId?: number) => {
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
    void selectStudent(selectedId.value, Number((event.target as HTMLSelectElement).value))
}

onUnmounted(() => {
  overviewRequest++
})

onMounted(async () => {
  try {
    students.value = (await guardianAPI.getStudents()).data
    if (students.value[0]) await selectStudent(students.value[0].id)
  } catch {
    ElMessage.error('학생 정보를 불러오지 못했습니다.')
  } finally {
    loading.value = false
  }
})

const logout = async () => {
  await authStore.logout()
  await router.replace('/login')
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
          @click="selectStudent(student.id)"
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
        <el-button size="small" @click="selectedId && selectStudent(selectedId, selectedClassId)"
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
  </main>
</template>

<style scoped>
.guardian-page {
  max-width: 920px;
  min-height: 100vh;
  margin: 0 auto;
  padding: 28px 18px 60px;
}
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
