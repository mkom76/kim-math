<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { useRouter } from 'vue-router'
import { guardianAPI, type GuardianStudentOverview, type GuardianStudentSummary } from '@/api/client'
import { useAuthStore } from '@/stores/auth'

const router = useRouter()
const authStore = useAuthStore()
const loading = ref(true)
const students = ref<GuardianStudentSummary[]>([])
const selectedId = ref<number>()
const overview = ref<GuardianStudentOverview>()

const selectStudent = async (id: number) => {
  selectedId.value = id
  overview.value = (await guardianAPI.getStudentOverview(id)).data
}

onMounted(async () => {
  try {
    students.value = (await guardianAPI.getStudents()).data
    if (students.value[0]) await selectStudent(students.value[0].id)
  } catch { ElMessage.error('학생 정보를 불러오지 못했습니다.') }
  finally { loading.value = false }
})

const logout = async () => {
  await authStore.logout()
  await router.replace('/login')
}

const unlink = async () => {
  if (!selectedId.value) return
  await ElMessageBox.confirm('이 학생과의 연결을 해제할까요?', '학생 연결 해제', { type: 'warning' })
  await guardianAPI.unlinkStudent(selectedId.value)
  students.value = students.value.filter(student => student.id !== selectedId.value)
  overview.value = undefined
  if (students.value[0]) await selectStudent(students.value[0].id)
}

const attendanceLabel = (status?: string) => ({ PRESENT: '출석', ABSENT: '결석', LATE: '지각', EARLY_LEAVE: '조퇴', VIDEO: '영상' }[status || ''] || '미입력')
</script>

<template>
  <main class="guardian-page" v-loading="loading">
    <header><div><span>GUARDIAN</span><h1>학생 학습 현황</h1><p>연결된 학생의 정보를 읽기 전용으로 확인합니다.</p></div><el-button @click="logout">로그아웃</el-button></header>
    <el-empty v-if="!loading && students.length === 0" description="연결된 학생이 없습니다." />
    <template v-else-if="overview">
      <div class="student-tabs"><el-button v-for="student in students" :key="student.id" :type="selectedId === student.id ? 'primary' : 'default'" @click="selectStudent(student.id)">{{ student.name }}</el-button></div>
      <el-card shadow="never" class="profile"><div class="record-head"><div><h2>{{ overview.student.name }}</h2><p>{{ overview.student.school }} · {{ overview.student.grade }}</p><small>{{ overview.student.academyName }} {{ overview.student.className }}</small></div><el-button type="danger" plain size="small" @click="unlink">연결 해제</el-button></div></el-card>
      <section><h2>최근 수업과 피드백</h2><el-empty v-if="overview.lessons.length === 0" description="기록이 없습니다." /><div v-else class="record-list"><el-card v-for="lesson in overview.lessons" :key="lesson.lessonDate" shadow="never"><div class="record-head"><strong>{{ lesson.lessonDate }}</strong><el-tag size="small">{{ attendanceLabel(lesson.attendanceStatus) }}</el-tag></div><p v-if="lesson.instructorFeedback">{{ lesson.instructorFeedback }}</p><small v-if="lesson.announcement">공지: {{ lesson.announcement }}</small></el-card></div></section>
      <section><h2>최근 숙제</h2><el-empty v-if="overview.homeworks.length === 0" description="기록이 없습니다." /><div v-else class="record-list"><el-card v-for="homework in overview.homeworks" :key="`${homework.title}-${homework.dueDate}`" shadow="never"><div class="record-head"><strong>{{ homework.title }}</strong><span>{{ homework.dueDate || '기한 없음' }}</span></div><p>완성도 {{ homework.completion ?? '미채점' }}<template v-if="homework.completion != null">%</template></p></el-card></div></section>
      <section><h2>최근 시험</h2><el-empty v-if="overview.tests.length === 0" description="기록이 없습니다." /><div v-else class="record-list"><el-card v-for="test in overview.tests" :key="`${test.title}-${test.submittedAt}`" shadow="never"><div class="record-head"><strong>{{ test.title }}</strong><span>{{ test.submittedAt ? new Date(test.submittedAt).toLocaleDateString() : '' }}</span></div><p>{{ test.scoreVisible ? `점수 ${test.score ?? '미채점'}` : '점수는 아직 공개되지 않았습니다.' }}</p></el-card></div></section>
    </template>
  </main>
</template>

<style scoped>
.guardian-page { max-width: 920px; min-height: 100vh; margin: 0 auto; padding: 28px 18px 60px; }
header { display: flex; justify-content: space-between; align-items: flex-start; gap: 16px; margin-bottom: 24px; } header span { color: #409eff; font-size: 12px; font-weight: 800; } h1 { margin: 4px 0; } header p, .profile p { color: #606266; }
.student-tabs { display: flex; gap: 8px; margin-bottom: 16px; overflow-x: auto; }.profile { margin-bottom: 28px; border-radius: 14px; }.profile h2, .profile p { margin: 0 0 6px; }
section { margin-top: 26px; } section > h2 { font-size: 18px; }.record-list { display: grid; gap: 10px; }.record-head { display: flex; justify-content: space-between; align-items: center; gap: 12px; }.record-list p { margin: 10px 0 0; line-height: 1.55; }.record-list small { display: block; margin-top: 8px; color: #909399; }
</style>
