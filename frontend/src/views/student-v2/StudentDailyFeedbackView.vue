<script setup lang="ts">
import HomeworkAnalysis from '@/components/HomeworkAnalysis.vue'
import { computed, onMounted, ref, shallowRef } from 'vue'
import { ElMessage } from 'element-plus'
import { ArrowLeft } from '@element-plus/icons-vue'
import {
  dailyFeedbackAPI,
  aiFeedbackAPI,
  type AuthResponse,
  type DailyFeedback,
  authAPI,
  lessonAPI,
  type Lesson,
  studentAPI,
  studentHomeworkAPI,
  type StudentHomework,
} from '@/api/client'
import { useRouter, useRoute } from 'vue-router'
import { useBreakpoint } from '@/composables/useBreakpoint'
import QuestionedQuestionsPicker from '@/components/QuestionedQuestionsPicker.vue'

const router = useRouter()
const route = useRoute()
const loading = ref(false)
const feedback = ref<DailyFeedback | null>(null)
const followUps = ref<StudentHomework[]>([])
const currentUser = ref<AuthResponse | null>(null)
const lessons = ref<Lesson[]>([])
const selectedLessonId = ref<number | null>(null)
const selectedLesson = ref<Lesson | null>(null)
const studentId = ref<number | null>(null)
const studentName = ref<string>('')
const isTeacherView = computed(() => route.params.id !== undefined)

// 피드백 편집 상태
const isEditingFeedback = ref(false)
const editedFeedback = ref('')
const editedAuthorName = ref('')

// AI 피드백 생성 상태
const isGeneratingAiFeedback = ref(false)
const usedAiFeedback = ref(false)
const selectedModel = ref('gpt-6.1-sol')
const modelOptions = [
  { label: 'GPT-6.1 Sol (기본)', value: 'gpt-6.1-sol' },
  { label: 'GPT-6 Luna', value: 'gpt-6-luna' },
  { label: 'GPT-5 Mini', value: 'gpt-5-mini' },
]

const generateAiFeedback = async () => {
  if (
    (!feedback.value?.todayTest && !feedback.value?.todayHomework) ||
    !studentId.value ||
    !selectedLessonId.value ||
    !currentUser.value?.userId
  )
    return
  isGeneratingAiFeedback.value = true
  try {
    const response = await aiFeedbackAPI.generate({
      studentId: studentId.value,
      lessonId: selectedLessonId.value,
      teacherId: currentUser.value.userId,
      model: selectedModel.value,
    })
    editedFeedback.value = response.generatedFeedback
    usedAiFeedback.value = true
  } catch {
    ElMessage.error('AI 피드백 생성에 실패했습니다')
  } finally {
    isGeneratingAiFeedback.value = false
  }
}

const { isMobile } = useBreakpoint()

const containerPadding = computed(() => (isMobile.value ? '12px' : '24px'))
const h1FontSize = computed(() => (isMobile.value ? '26px' : isTeacherView.value ? '28px' : '32px'))
const h3FontSize = computed(() => (isMobile.value ? '16px' : '16px'))
const sectionTitleFontSize = computed(() => (isMobile.value ? '17px' : '20px'))
const labelFontSize = computed(() => (isMobile.value ? '14px' : '16px'))
const textFontSize = computed(() => (isMobile.value ? '15px' : '15px'))
const smallTextFontSize = computed(() => (isMobile.value ? '13px' : '13px'))
const tableFontSize = computed(() => (isMobile.value ? '13px' : '14px'))

const fetchLessons = async () => {
  try {
    const userRes = await authAPI.getCurrentUser()
    currentUser.value = userRes.data

    if (!currentUser.value?.userId) {
      router.push('/login')
      return
    }

    // 선생님이 학생 피드백을 보는 경우와 학생이 본인 피드백을 보는 경우 구분
    if (isTeacherView.value) {
      studentId.value = Number(route.params.id)
    } else {
      studentId.value = currentUser.value.userId
    }

    // 학생 정보에서 classId 가져오기
    const resolvedStudentId = studentId.value
    if (resolvedStudentId == null) return
    const studentRes = await studentAPI.getStudent(resolvedStudentId)
    studentName.value = studentRes.data.name
    await fetchFollowUps()
    const classId = studentRes.data.classId

    if (classId) {
      const lessonsRes = await lessonAPI.getLessonsByClass(classId)
      lessons.value = lessonsRes.data

      // 오늘 날짜와 가장 가까운 레슨 자동 선택
      const now = new Date()
      const today = `${now.getFullYear()}-${String(now.getMonth() + 1).padStart(2, '0')}-${String(now.getDate()).padStart(2, '0')}`
      const todayLesson = lessons.value.find((l) => l.lessonDate === today)

      if (todayLesson?.id) {
        selectedLessonId.value = todayLesson.id
      } else {
        // 오늘 레슨이 없으면 가장 최근 레슨 선택
        selectedLessonId.value = lessons.value[0]?.id ?? null
      }

      // 선택된 레슨의 피드백 가져오기
      if (selectedLessonId.value) {
        await fetchFeedback()
      }
    }
  } catch {
    ElMessage.error('수업 목록을 불러오는데 실패했습니다')
  }
}

const fetchFeedback = async () => {
  if (!selectedLessonId.value || !studentId.value) return

  loading.value = true
  try {
    // Fetch lesson details
    const lessonRes = await lessonAPI.getLesson(selectedLessonId.value)
    selectedLesson.value = lessonRes.data

    // Fetch feedback
    const feedbackRes = await dailyFeedbackAPI.getDailyFeedback(
      studentId.value,
      selectedLessonId.value,
    )
    feedback.value = feedbackRes.data
  } catch (error: unknown) {
    const status = (error as { response?: { status?: number } }).response?.status
    if (status === 404) {
      ElMessage.warning('해당 수업의 피드백이 없습니다')
      feedback.value = null
    } else {
      ElMessage.error('피드백을 불러오는데 실패했습니다')
    }
  } finally {
    loading.value = false
  }
}

const fetchFollowUps = async () => {
  if (!studentId.value) return
  try {
    const res = await studentHomeworkAPI.getFollowUps(studentId.value)
    followUps.value = res.data
  } catch {
    // non-blocking — main view should still render
    followUps.value = []
  }
}

const onLessonChange = () => {
  fetchFeedback()
}

// 다음 수업 숙제 + 미완성 숙제(재제출대상)를 하나의 리스트로 합침
const nextHomeworks = computed(() => {
  const list: Array<{
    studentHomeworkId?: number
    lessonDate?: string
    homeworkId?: number
    homeworkTitle: string
    questionCount?: number
    dueDate?: string
    completion?: number | null
    incorrectQuestions?: string
    unsolvedQuestions?: string
    questionedQuestions?: string
    isFollowUp: boolean
  }> = []

  // 다음 수업 숙제
  if (feedback.value?.nextHomework) {
    const nh = feedback.value.nextHomework
    list.push({
      studentHomeworkId: nh.studentHomeworkId,
      homeworkId: nh.homeworkId,
      homeworkTitle: nh.homeworkTitle,
      questionCount: nh.questionCount,
      dueDate: nh.dueDate,
      completion: nh.completion,
      incorrectQuestions: nh.incorrectQuestions,
      unsolvedQuestions: nh.unsolvedQuestions,
      questionedQuestions: nh.questionedQuestions,
      isFollowUp: false,
    })
  }

  // 미완성 숙제 (재제출대상)
  for (const fu of followUps.value) {
    if (fu.id === feedback.value?.nextHomework?.studentHomeworkId) continue
    list.push({
      studentHomeworkId: fu.id,
      lessonDate: fu.lessonDate,
      homeworkId: fu.homeworkId,
      homeworkTitle: fu.homeworkTitle || '',
      questionCount: fu.questionCount,
      dueDate: fu.dueDate,
      completion: fu.completion,
      incorrectQuestions: fu.incorrectQuestions,
      unsolvedQuestions: fu.unsolvedQuestions,
      questionedQuestions: fu.questionedQuestions,
      isFollowUp: true,
    })
  }

  return list
})

// 질문 표시 바텀시트 상태
const questionPickerVisible = ref(false)
const questionPickerSave = shallowRef<(value: string) => Promise<void>>(async () => {})
const questionPickerStudentHomeworkId = ref<number | undefined>(undefined)
const questionPickerInitialValue = ref<string | null>(null)
const questionPickerQuestionCount = ref<number>(0)

const openQuestionPicker = (hw: {
  studentHomeworkId?: number
  homeworkId?: number
  questionCount?: number
  questionedQuestions?: string
}) => {
  if (!hw.homeworkId || !hw.questionCount) return
  questionPickerStudentHomeworkId.value = hw.studentHomeworkId
  const targetStudentId = studentId.value
  const targetHomeworkId = hw.homeworkId
  const targetRecordId = hw.studentHomeworkId
  questionPickerSave.value = value => saveQuestionedQuestions(value, targetStudentId, targetHomeworkId, targetRecordId)
  questionPickerInitialValue.value = hw.questionedQuestions || null
  questionPickerQuestionCount.value = hw.questionCount
  questionPickerVisible.value = true
}

const saveQuestionedQuestions = async (value: string, targetStudentId: number | null, targetHomeworkId: number, targetRecordId?: number) => {
  if (!targetStudentId) return
  try {
    await studentHomeworkAPI.updateQuestionedQuestions(
      targetStudentId,
      targetHomeworkId,
      value,
      targetRecordId,
    )
    // Optimistically reflect in local state so the card text updates without refetch
    if (feedback.value?.nextHomework && feedback.value.nextHomework.studentHomeworkId === targetRecordId) {
      feedback.value.nextHomework.questionedQuestions = value || undefined
    }
    const fu = followUps.value.find((f) => f.id === targetRecordId)
    if (fu) fu.questionedQuestions = value || undefined
  } catch (error) {
    ElMessage.error('질문 저장에 실패했습니다')
    throw error
  }
}

const todayHomeworkStatus = computed(() => {
  if (!feedback.value?.todayHomework) return null
  const hw = feedback.value.todayHomework
  if (hw.completion === null || hw.completion === undefined) {
    return { status: 'not-started', text: '미완료', color: 'var(--student-muted)' }
  } else if (hw.completion >= 80) {
    return { status: 'excellent', text: '완료', color: 'var(--student-success)' }
  } else if (hw.completion >= 50) {
    return { status: 'good', text: '진행중', color: 'var(--student-warning)' }
  } else {
    return { status: 'needs-work', text: '미흡', color: 'var(--student-danger)' }
  }
})

const incorrectQuestionsWithRate = computed(() => {
  if (!feedback.value?.todayTest) return []

  const accuracyMap = new Map(
    feedback.value.todayTest.questionAccuracyRates.map((q) => [q.questionNumber, q]),
  )

  return feedback.value.todayTest.incorrectQuestions
    .map((qNum) => {
      const question = accuracyMap.get(qNum)
      const correctRate = question?.correctRate ?? 0
      return {
        questionNumber: qNum,
        topic: question?.topic,
        academyCorrectRate: correctRate,
        difficulty: getDifficulty(correctRate),
      }
    })
    .sort((a, b) => a.questionNumber - b.questionNumber)
})

const getDifficulty = (correctRate: number) => {
  if (correctRate >= 80) return { level: 'easy', text: '쉬움', color: 'var(--student-success)' }
  if (correctRate >= 60) return { level: 'medium', text: '보통', color: 'var(--student-primary)' }
  if (correctRate >= 40) return { level: 'hard', text: '어려움', color: 'var(--student-warning)' }
  return { level: 'very-hard', text: '매우 어려움', color: 'var(--student-danger)' }
}

const startEditingFeedback = async () => {
  editedFeedback.value = feedback.value?.instructorFeedback || ''
  // AI 일괄 생성으로 박힌 'AI' 작성자는 사람이 편집하는 시점에 비우고
  // 아래에서 현재 로그인 사용자 이름으로 보정한다 (사람이 수정한 피드백이 'AI'로 남는 문제 방지)
  editedAuthorName.value =
    feedback.value?.feedbackAuthor === 'AI' ? '' : feedback.value?.feedbackAuthor || ''

  // 작성자 이름이 없으면 현재 사용자 이름 가져오기
  if (!editedAuthorName.value) {
    try {
      const userRes = await authAPI.getCurrentUser()
      editedAuthorName.value = userRes.data.name || ''
    } catch {
      console.error('Failed to get current user')
    }
  }

  isEditingFeedback.value = true
}

const cancelEditingFeedback = () => {
  isEditingFeedback.value = false
  editedFeedback.value = ''
  editedAuthorName.value = ''
  usedAiFeedback.value = false
}

const saveFeedback = async () => {
  if (!editedFeedback.value.trim()) {
    ElMessage.warning('피드백 내용을 입력해주세요')
    return
  }

  if (!selectedLessonId.value || !studentId.value) {
    ElMessage.error('수업 또는 학생 정보를 찾을 수 없습니다')
    return
  }

  try {
    await dailyFeedbackAPI.updateInstructorFeedback(
      studentId.value,
      selectedLessonId.value,
      editedFeedback.value,
      editedAuthorName.value,
      usedAiFeedback.value,
    )

    ElMessage.success('피드백이 저장되었습니다')
    isEditingFeedback.value = false
    usedAiFeedback.value = false

    // 피드백 다시 불러오기
    await fetchFeedback()
  } catch {
    ElMessage.error('피드백 저장에 실패했습니다')
  }
}

onMounted(() => {
  fetchLessons()
})
</script>

<template>
  <div
    :class="[
      'feedback-view',
      {
        'student-page student-page--wide student-feedback': !isTeacherView,
        'teacher-view': isTeacherView,
      },
    ]"
    v-loading="loading"
    :style="
      isTeacherView
        ? { padding: containerPadding, maxWidth: '1200px', margin: '0 auto' }
        : undefined
    "
  >
    <!-- 선생님용 헤더 (뒤로가기 버튼 포함) -->
    <el-card v-if="isTeacherView" shadow="never" style="margin-bottom: 24px">
      <div style="display: flex; justify-content: space-between; align-items: center">
        <div>
          <h1
            :style="{
              margin: '0 0 8px',
              fontSize: h1FontSize,
              fontWeight: 600,
              color: 'var(--student-ink)',
            }"
          >
            {{ studentName }}님의 수업 피드백
          </h1>
        </div>
        <el-button @click="router.push(`/students/${studentId}`)" :icon="ArrowLeft" size="large">
          학생 상세로
        </el-button>
      </div>
    </el-card>

    <!-- 선생님용 수업 선택 -->
    <el-card
      v-if="isTeacherView"
      class="feedback-selector"
      shadow="never"
      style="margin-bottom: 24px"
    >
      <div style="text-align: center">
        <p
          v-if="feedback"
          :style="{ margin: '0 0 16px', color: 'var(--student-muted)', fontSize: labelFontSize }"
        >
          {{
            new Date(feedback.lessonDate).toLocaleDateString('ko-KR', {
              year: 'numeric',
              month: 'long',
              day: 'numeric',
              weekday: 'long',
            })
          }}
        </p>

        <!-- 수업 선택 -->
        <div style="max-width: 400px; margin: 0 auto">
          <el-select
            v-model="selectedLessonId"
            placeholder="수업을 선택하세요"
            style="width: 100%"
            @change="onLessonChange"
            size="large"
          >
            <el-option
              v-for="lesson in lessons"
              :key="lesson.id"
              :label="
                new Date(lesson.lessonDate).toLocaleDateString('ko-KR', {
                  year: 'numeric',
                  month: 'long',
                  day: 'numeric',
                  weekday: 'long',
                })
              "
              :value="lesson.id"
            />
          </el-select>
        </div>
      </div>
    </el-card>

    <!-- 학생용 헤더와 수업 선택: 좁은 화면에서 잘리지 않도록 카드 래퍼를 사용하지 않는다. -->
    <section
      v-else
      class="feedback-selector feedback-selector--student"
      aria-labelledby="student-feedback-title"
    >
      <header class="student-page__header feedback-page-header">
        <div>
          <p class="student-page__eyebrow">DAILY FEEDBACK</p>
          <h1
            id="student-feedback-title"
            class="student-page__title"
            :style="{ fontSize: h1FontSize }"
          >
            수업 피드백
          </h1>
          <p v-if="!feedback" class="student-page__subtitle">
            수업을 선택해 오늘의 숙제와 코멘트를 확인하세요.
          </p>
        </div>
      </header>
      <p v-if="feedback" class="feedback-selector__date" :style="{ fontSize: labelFontSize }">
        {{
          new Date(feedback.lessonDate).toLocaleDateString('ko-KR', {
            year: 'numeric',
            month: 'long',
            day: 'numeric',
            weekday: 'long',
          })
        }}
      </p>
      <div class="feedback-selector__control">
        <el-select
          v-model="selectedLessonId"
          placeholder="수업을 선택하세요"
          style="width: 100%"
          @change="onLessonChange"
          size="large"
        >
          <el-option
            v-for="lesson in lessons"
            :key="lesson.id"
            :label="
              new Date(lesson.lessonDate).toLocaleDateString('ko-KR', {
                year: 'numeric',
                month: 'long',
                day: 'numeric',
                weekday: 'long',
              })
            "
            :value="lesson.id"
          />
        </el-select>
      </div>
    </section>

    <!-- Announcement (공지사항 - 맨 위) -->
    <el-card v-if="selectedLesson?.announcement" shadow="never" style="margin-bottom: 24px">
      <template #header>
        <div style="display: flex; align-items: center; gap: 8px">
          <el-icon size="20" color="var(--student-warning)"><BellFilled /></el-icon>
          <span :style="{ fontWeight: 600, fontSize: labelFontSize }">공지사항</span>
        </div>
      </template>
      <div
        :style="{
          background: 'var(--student-danger-soft)',
          padding: '20px',
          borderRadius: '8px',
          lineHeight: '1.8',
          fontSize: textFontSize,
          color: 'var(--student-ink)',
          whiteSpace: 'pre-wrap',
        }"
      >
        {{ selectedLesson.announcement }}
      </div>
    </el-card>

    <div v-if="feedback">
      <el-row :gutter="24" style="margin-bottom: 24px">
        <el-col :xs="24" :sm="24" :md="12">
          <el-card shadow="never">
            <template #header>
              <div style="display: flex; align-items: center; gap: 8px">
                <el-icon size="20" color="var(--student-primary)"><Document /></el-icon>
                <span :style="{ fontWeight: 600, fontSize: labelFontSize }">오늘의 숙제</span>
              </div>
            </template>

            <div v-if="feedback.todayHomework">
              <div
                :style="{
                  fontSize: sectionTitleFontSize,
                  fontWeight: 600,
                  marginBottom: isMobile ? '12px' : '16px',
                }"
              >
                {{ feedback.todayHomework.homeworkTitle }}
              </div>

              <HomeworkAnalysis v-if="feedback.todayHomework.analysis" :homework="feedback.todayHomework" />
              <el-descriptions v-else
                :column="1"
                border
                :size="isMobile ? 'small' : 'default'"
                :style="{ fontSize: tableFontSize }"
              >
                <el-descriptions-item
                  label="문제 수"
                  :label-style="{ fontSize: tableFontSize, padding: isMobile ? '8px' : '12px' }"
                  :content-style="{ fontSize: tableFontSize, padding: isMobile ? '8px' : '12px' }"
                >
                  {{ feedback.todayHomework.questionCount }}문제
                </el-descriptions-item>
                <el-descriptions-item
                  label="완성도"
                  :label-style="{ fontSize: tableFontSize, padding: isMobile ? '8px' : '12px' }"
                  :content-style="{ fontSize: tableFontSize, padding: isMobile ? '8px' : '12px' }"
                >
                  <div
                    :style="{
                      display: 'flex',
                      alignItems: 'center',
                      gap: isMobile ? '8px' : '12px',
                    }"
                  >
                    <el-progress
                      :percentage="feedback.todayHomework.completion || 0"
                      :color="todayHomeworkStatus?.color"
                      style="flex: 1"
                      :stroke-width="isMobile ? 4 : 6"
                    />
                  </div>
                  <div
                    v-if="
                      feedback.todayHomework.incorrectCount !== null &&
                      feedback.todayHomework.incorrectCount !== undefined
                    "
                    :style="{ marginTop: isMobile ? '6px' : '8px', fontSize: smallTextFontSize }"
                  >
                    <div style="color: var(--student-danger); font-weight: 500">
                      오답 개수: {{ feedback.todayHomework.incorrectCount }}개
                    </div>
                    <div style="color: var(--student-warning); font-weight: 500; margin-top: 4px">
                      안 푼 문제: {{ feedback.todayHomework.unsolvedCount || 0 }}개
                    </div>
                    <div style="color: var(--student-muted); margin-top: 4px">
                      전체: {{ feedback.todayHomework.questionCount }}문제
                    </div>
                  </div>
                </el-descriptions-item>
                <el-descriptions-item
                  label="마감일"
                  v-if="feedback.todayHomework.dueDate"
                  :label-style="{ fontSize: tableFontSize, padding: isMobile ? '8px' : '12px' }"
                  :content-style="{ fontSize: tableFontSize, padding: isMobile ? '8px' : '12px' }"
                >
                  {{ new Date(feedback.todayHomework.dueDate).toLocaleDateString('ko-KR') }}
                </el-descriptions-item>
              </el-descriptions>
            </div>
            <el-empty v-else description="오늘 숙제가 없습니다" :image-size="80" />
          </el-card>
        </el-col>

        <el-col :xs="24" :sm="24" :md="12">
          <el-card shadow="never">
            <template #header>
              <div style="display: flex; align-items: center; gap: 8px">
                <el-icon size="20" color="var(--student-success)"><Calendar /></el-icon>
                <span :style="{ fontWeight: 600, fontSize: labelFontSize }">다음 수업 숙제</span>
                <el-badge
                  v-if="nextHomeworks.length > 1"
                  :value="nextHomeworks.length"
                  type="primary"
                />
              </div>
            </template>

            <div v-if="nextHomeworks.length > 0">
              <div
                v-for="(hw, idx) in nextHomeworks"
                :key="idx"
                :style="{
                  marginBottom: idx < nextHomeworks.length - 1 ? (isMobile ? '16px' : '20px') : '0',
                  paddingBottom:
                    idx < nextHomeworks.length - 1 ? (isMobile ? '16px' : '20px') : '0',
                  borderBottom:
                    idx < nextHomeworks.length - 1 ? '1px solid var(--student-border)' : 'none',
                }"
              >
                <div
                  :style="{
                    fontSize: sectionTitleFontSize,
                    fontWeight: 600,
                    marginBottom: isMobile ? '12px' : '16px',
                    display: 'flex',
                    alignItems: 'center',
                    gap: '8px',
                  }"
                >
                  {{ hw.homeworkTitle }}
                  <span v-if="hw.lessonDate" style="font-size: 12px; color: var(--student-muted)">{{ hw.lessonDate }} 수업</span>
                  <el-tag v-if="hw.isFollowUp" type="danger" size="small">재제출대상</el-tag>
                </div>

                <el-descriptions
                  :column="1"
                  border
                  :size="isMobile ? 'small' : 'default'"
                  :style="{ fontSize: tableFontSize }"
                >
                  <el-descriptions-item
                    v-if="hw.questionCount"
                    label="문제 수"
                    :label-style="{ fontSize: tableFontSize, padding: isMobile ? '8px' : '12px' }"
                    :content-style="{ fontSize: tableFontSize, padding: isMobile ? '8px' : '12px' }"
                  >
                    {{ hw.questionCount }}문제
                  </el-descriptions-item>
                  <el-descriptions-item
                    label="마감일"
                    v-if="hw.dueDate"
                    :label-style="{ fontSize: tableFontSize, padding: isMobile ? '8px' : '12px' }"
                    :content-style="{ fontSize: tableFontSize, padding: isMobile ? '8px' : '12px' }"
                  >
                    {{ new Date(hw.dueDate).toLocaleDateString('ko-KR') }}
                  </el-descriptions-item>
                  <el-descriptions-item
                    v-if="hw.isFollowUp && hw.completion !== null && hw.completion !== undefined"
                    label="완성도"
                    :label-style="{ fontSize: tableFontSize, padding: isMobile ? '8px' : '12px' }"
                    :content-style="{ fontSize: tableFontSize, padding: isMobile ? '8px' : '12px' }"
                  >
                    <span
                      :style="{
                        fontWeight: 600,
                        color:
                          hw.completion >= 80
                            ? 'var(--student-success)'
                            : hw.completion >= 50
                              ? 'var(--student-warning)'
                              : 'var(--student-danger)',
                      }"
                    >
                      {{ hw.completion }}%
                    </span>
                  </el-descriptions-item>
                  <el-descriptions-item
                    v-if="hw.isFollowUp && hw.incorrectQuestions"
                    label="오답 문항"
                    :label-style="{ fontSize: tableFontSize, padding: isMobile ? '8px' : '12px' }"
                    :content-style="{
                      fontSize: tableFontSize,
                      padding: isMobile ? '8px' : '12px',
                      color: 'var(--student-danger)',
                    }"
                  >
                    {{ hw.incorrectQuestions }}
                  </el-descriptions-item>
                  <el-descriptions-item
                    v-if="hw.isFollowUp && hw.unsolvedQuestions"
                    label="안 푼 문항"
                    :label-style="{ fontSize: tableFontSize, padding: isMobile ? '8px' : '12px' }"
                    :content-style="{
                      fontSize: tableFontSize,
                      padding: isMobile ? '8px' : '12px',
                      color: 'var(--student-warning)',
                    }"
                  >
                    {{ hw.unsolvedQuestions }}
                  </el-descriptions-item>
                  <el-descriptions-item
                    label="질문할 문항"
                    :label-style="{ fontSize: tableFontSize, padding: isMobile ? '8px' : '12px' }"
                    :content-style="{ fontSize: tableFontSize, padding: isMobile ? '8px' : '12px' }"
                  >
                    <div
                      :style="{
                        display: 'flex',
                        alignItems: 'center',
                        gap: '8px',
                        flexWrap: 'wrap',
                      }"
                    >
                      <span
                        :style="{
                          color: hw.questionedQuestions
                            ? 'var(--student-primary)'
                            : 'var(--student-text-disabled)',
                          fontWeight: hw.questionedQuestions ? 500 : 400,
                        }"
                      >
                        {{ hw.questionedQuestions || '표시된 질문 없음' }}
                      </span>
                      <el-button
                        v-if="!isTeacherView && hw.homeworkId && hw.questionCount"
                        type="primary"
                        plain
                        :size="isMobile ? 'small' : 'default'"
                        @click="openQuestionPicker(hw)"
                      >
                        질문 표시하기
                      </el-button>
                    </div>
                  </el-descriptions-item>
                </el-descriptions>
              </div>
            </div>
            <el-empty v-else description="다음 숙제가 없습니다" :image-size="80" />
          </el-card>
        </el-col>
      </el-row>

      <el-drawer
        v-model="questionPickerVisible"
        title="질문할 문항을 선택하세요"
        direction="btt"
        :size="isMobile ? '70%' : '50%'"
      >
        <QuestionedQuestionsPicker
          :key="questionPickerStudentHomeworkId"
          v-if="questionPickerVisible"
          :question-count="questionPickerQuestionCount"
          :initial-value="questionPickerInitialValue"
          :on-save="questionPickerSave"
        />
        <template #footer>
          <el-button type="primary" @click="questionPickerVisible = false">닫기</el-button>
        </template>
      </el-drawer>

      <el-card v-if="feedback.todayTest" shadow="never" style="margin-bottom: 24px">
        <template #header>
          <div style="display: flex; justify-content: space-between; align-items: center">
            <div style="display: flex; align-items: center; gap: 8px">
              <el-icon size="20" color="var(--student-warning)"><EditPen /></el-icon>
              <span :style="{ fontWeight: 600, fontSize: labelFontSize }">오늘의 시험 결과</span>
            </div>
            <el-tag :type="'success'" size="large">
              {{ feedback.todayTest.studentScore }}점
            </el-tag>
          </div>
        </template>

        <div style="margin-bottom: 20px">
          <h3 :style="{ margin: '0 0 12px', fontSize: h3FontSize, color: 'var(--student-ink)' }">
            {{ feedback.todayTest.testTitle }}
          </h3>
          <div style="display: flex; gap: 16px; align-items: center">
            <div
              style="
                padding: 8px 16px;
                background: var(--student-primary-soft);
                border-radius: 6px;
                border-left: 3px solid var(--student-primary);
              "
            >
              <span :style="{ color: 'var(--student-muted)', fontSize: smallTextFontSize }"
                >반 평균</span
              >
              <span
                :style="{
                  marginLeft: '8px',
                  fontWeight: 600,
                  color: 'var(--student-ink)',
                  fontSize: textFontSize,
                }"
              >
                {{ Math.round(feedback.todayTest.classAverage) }}점
              </span>
            </div>
            <div
              style="
                padding: 8px 16px;
                background: var(--student-danger-soft);
                border-radius: 6px;
                border-left: 3px solid var(--student-danger);
              "
            >
              <span :style="{ color: 'var(--student-muted)', fontSize: smallTextFontSize }"
                >반 등수</span
              >
              <span
                :style="{
                  marginLeft: '8px',
                  fontWeight: 600,
                  color: 'var(--student-ink)',
                  fontSize: textFontSize,
                }"
              >
                {{ feedback.todayTest.rank }}등
              </span>
            </div>
          </div>
        </div>

        <div v-if="incorrectQuestionsWithRate.length > 0">
          <div
            :style="{
              fontWeight: 600,
              marginBottom: isMobile ? '8px' : '12px',
              color: 'var(--student-danger)',
              fontSize: labelFontSize,
            }"
          >
            틀린 문제 분석 ({{ incorrectQuestionsWithRate.length }}개)
          </div>
          <el-table
            :data="incorrectQuestionsWithRate"
            stripe
            :style="{ fontSize: tableFontSize }"
            :size="isMobile ? 'small' : 'default'"
            :header-cell-style="{ fontSize: tableFontSize, padding: isMobile ? '6px 0' : '12px 0' }"
            :cell-style="{ fontSize: tableFontSize, padding: isMobile ? '6px 2px' : '12px 8px' }"
          >
            <el-table-column
              prop="questionNumber"
              :label="isMobile ? '문제 / 유형' : '문제 번호'"
              :width="isMobile ? 130 : 120"
              align="center"
            >
              <template #default="{ row }">
                <el-tag
                  type="danger"
                  :size="isMobile ? 'small' : 'default'"
                  :style="{ fontSize: tableFontSize }"
                  >{{ row.questionNumber }}번</el-tag
                >
                <div
                  v-if="isMobile"
                  :style="{
                    marginTop: '4px',
                    color: row.topic ? 'var(--student-primary)' : 'var(--student-muted)',
                    fontSize: smallTextFontSize,
                    lineHeight: 1.3,
                  }"
                >
                  {{ row.topic || '유형 미지정' }}
                </div>
              </template>
            </el-table-column>
            <el-table-column v-if="!isMobile" label="유형" min-width="160">
              <template #default="{ row }">
                <span
                  :style="{
                    color: row.topic ? 'var(--student-primary)' : 'var(--student-muted)',
                  }"
                  >{{ row.topic || '유형 미지정' }}</span
                >
              </template>
            </el-table-column>
            <el-table-column label="학원 평균 정답률" align="center">
              <template #default="{ row }">
                <div
                  :style="{ display: 'flex', alignItems: 'center', gap: isMobile ? '4px' : '8px' }"
                >
                  <el-progress
                    :percentage="Math.round(row.academyCorrectRate)"
                    :color="row.difficulty.color"
                    :show-text="false"
                    :style="{ flex: 1, fontSize: tableFontSize }"
                    :stroke-width="isMobile ? 4 : 6"
                  />
                  <span
                    :style="{
                      fontWeight: 300,
                      color: 'var(--student-text)',
                      fontSize: tableFontSize,
                      whiteSpace: 'nowrap',
                    }"
                  >
                    {{ Math.round(row.academyCorrectRate) }}%
                  </span>
                </div>
              </template>
            </el-table-column>
            <el-table-column label="난이도" :width="isMobile ? 90 : 130" align="center">
              <template #default="{ row }">
                <el-tag
                  :color="row.difficulty.color"
                  :size="isMobile ? 'small' : 'default'"
                  :style="{ color: 'white', border: 'none', fontSize: tableFontSize }"
                >
                  {{ row.difficulty.text }}
                </el-tag>
              </template>
            </el-table-column>
          </el-table>
        </div>

        <el-empty v-else description="모든 문제를 맞췄습니다! 훌륭해요!" :image-size="80">
          <template #image>
            <el-icon size="80" color="var(--student-success)"><CircleCheck /></el-icon>
          </template>
        </el-empty>

        <!-- 서술형 답안 섹션 -->
        <div
          v-if="feedback.todayTest.essayDetails && feedback.todayTest.essayDetails.length > 0"
          :style="{ marginTop: isMobile ? '16px' : '24px' }"
        >
          <div
            :style="{
              fontWeight: 600,
              marginBottom: isMobile ? '8px' : '12px',
              color: 'var(--student-warning)',
              fontSize: labelFontSize,
            }"
          >
            서술형 답안 ({{ feedback.todayTest.essayDetails.length }}문제)
          </div>
          <div
            v-for="essay in feedback.todayTest.essayDetails"
            :key="essay.questionNumber"
            :style="{
              border: '1px solid var(--student-border)',
              borderRadius: '8px',
              padding: isMobile ? '12px' : '16px',
              marginBottom: isMobile ? '10px' : '12px',
              borderLeft:
                essay.earnedPoints != null
                  ? '4px solid var(--student-success)'
                  : '4px solid var(--student-warning)',
            }"
          >
            <!-- 문제 번호 + 채점 상태 -->
            <div
              style="
                display: flex;
                justify-content: space-between;
                align-items: center;
                flex-wrap: wrap;
                gap: 8px;
                margin-bottom: 10px;
              "
            >
              <div style="display: flex; align-items: center; gap: 8px; flex-wrap: wrap">
                <div
                  :style="{
                    display: 'flex',
                    flexDirection: isMobile ? 'column' : 'row',
                    alignItems: 'center',
                    gap: isMobile ? '4px' : '8px',
                  }"
                >
                  <el-tag type="warning" :size="isMobile ? 'small' : 'default'"
                    >{{ essay.questionNumber }}번 (서술형)</el-tag
                  >
                  <span
                    :style="{
                      color: essay.topic ? 'var(--student-primary)' : 'var(--student-muted)',
                      fontSize: smallTextFontSize,
                      lineHeight: 1.3,
                      textAlign: 'center',
                    }"
                  >
                    {{ essay.topic || '유형 미지정' }}
                  </span>
                </div>
                <el-tag
                  type="info"
                  effect="plain"
                  :size="isMobile ? 'small' : 'default'"
                  :style="{ fontSize: smallTextFontSize }"
                >
                  만점 {{ essay.maxPoints }}점
                </el-tag>
              </div>
              <!-- 채점 완료 -->
              <div
                v-if="essay.earnedPoints != null"
                style="display: flex; align-items: center; gap: 6px"
              >
                <el-tag type="success" :size="isMobile ? 'small' : 'default'">
                  {{ essay.earnedPoints }} / {{ essay.maxPoints }}점
                </el-tag>
              </div>
              <!-- 채점 대기 -->
              <el-tag v-else type="warning" effect="plain" :size="isMobile ? 'small' : 'default'">
                ⏳ 채점 대기 중
              </el-tag>
            </div>

            <!-- 내 답안 -->
            <div
              :style="{
                background: 'var(--student-surface-soft)',
                borderRadius: '6px',
                padding: isMobile ? '8px 10px' : '10px 14px',
                fontSize: smallTextFontSize,
                color: 'var(--student-text)',
                whiteSpace: 'pre-wrap',
                lineHeight: '1.7',
                marginBottom: essay.teacherComment ? '10px' : '0',
              }"
            >
              <span :style="{ color: 'var(--student-muted)', fontSize: smallTextFontSize }"
                >내 답안
              </span>
              {{ essay.studentAnswer || '(미작성)' }}
            </div>

            <!-- 선생님 코멘트 -->
            <div
              v-if="essay.teacherComment"
              :style="{
                background: 'var(--student-primary-soft)',
                borderRadius: '6px',
                padding: isMobile ? '8px 10px' : '10px 14px',
                fontSize: smallTextFontSize,
                color: 'var(--student-ink)',
                marginTop: '8px',
                borderLeft: '3px solid var(--student-primary)',
              }"
            >
              <span
                :style="{
                  color: 'var(--student-primary)',
                  fontWeight: 600,
                  marginRight: '6px',
                  fontSize: smallTextFontSize,
                }"
                >선생님 코멘트</span
              >
              {{ essay.teacherComment }}
            </div>
          </div>
        </div>
      </el-card>

      <!-- 시험 없는 경우 표시 -->
      <el-card v-else shadow="never" style="margin-bottom: 24px">
        <template #header>
          <div style="display: flex; align-items: center; gap: 8px">
            <el-icon size="20" color="var(--student-muted)"><EditPen /></el-icon>
            <span :style="{ fontWeight: 600, fontSize: labelFontSize }">시험 결과</span>
          </div>
        </template>
        <el-empty description="응시한 시험이 없습니다" :image-size="80">
          <template #image>
            <el-icon size="80" color="var(--student-text-disabled)"><Document /></el-icon>
          </template>
        </el-empty>
      </el-card>

      <!-- Common Feedback (수업 공통 피드백 - 개별 피드백 위) -->
      <el-card v-if="selectedLesson?.commonFeedback" shadow="never" style="margin-bottom: 24px">
        <template #header>
          <div style="display: flex; align-items: center; gap: 8px">
            <el-icon size="20" color="var(--student-primary)"><ChatLineSquare /></el-icon>
            <span :style="{ fontWeight: 600, fontSize: labelFontSize }">수업 공통 피드백</span>
          </div>
        </template>
        <div
          :style="{
            background: 'var(--student-background)',
            padding: '20px',
            borderRadius: '8px',
            lineHeight: '1.8',
            fontSize: textFontSize,
            color: 'var(--student-ink)',
            whiteSpace: 'pre-wrap',
          }"
        >
          {{ selectedLesson.commonFeedback }}
        </div>
      </el-card>

      <el-card shadow="never">
        <template #header>
          <div style="display: flex; justify-content: space-between; align-items: center">
            <div style="display: flex; align-items: center; gap: 8px">
              <el-icon size="20" color="var(--student-danger)"><ChatDotRound /></el-icon>
              <span :style="{ fontWeight: 600, fontSize: labelFontSize }">개별 피드백</span>
            </div>
            <el-button
              v-if="isTeacherView && !isEditingFeedback"
              type="primary"
              size="small"
              @click="startEditingFeedback"
            >
              <el-icon style="margin-right: 4px"><Edit /></el-icon>
              {{ feedback.instructorFeedback ? '편집' : '작성' }}
            </el-button>
          </div>
        </template>

        <!-- 편집 모드 -->
        <div v-if="isEditingFeedback">
          <el-form label-width="80px">
            <el-form-item label="작성자">
              <el-input v-model="editedAuthorName" placeholder="선생님 이름" />
            </el-form-item>
            <el-form-item label="피드백">
              <div
                v-if="feedback?.todayTest || feedback?.todayHomework"
                style="
                  display: flex;
                  align-items: center;
                  gap: 8px;
                  margin-bottom: 8px;
                  flex-wrap: wrap;
                "
              >
                <el-select v-model="selectedModel" style="width: 180px" size="default">
                  <el-option
                    v-for="opt in modelOptions"
                    :key="opt.value"
                    :label="opt.label"
                    :value="opt.value"
                  />
                </el-select>
                <el-button
                  type="primary"
                  plain
                  :loading="isGeneratingAiFeedback"
                  @click="generateAiFeedback"
                >
                  AI 피드백 생성
                </el-button>
                <el-button
                  text
                  size="small"
                  @click="router.push('/settings/feedback-prompt')"
                  style="color: var(--student-muted)"
                >
                  <el-icon style="margin-right: 4px"><Setting /></el-icon>
                  프롬프트 설정
                </el-button>
              </div>
              <el-input
                v-model="editedFeedback"
                type="textarea"
                :rows="10"
                placeholder="학생에게 전달할 개별 피드백을 작성하세요..."
              />
            </el-form-item>
          </el-form>
          <div style="display: flex; gap: 12px; justify-content: flex-end">
            <el-button @click="cancelEditingFeedback">취소</el-button>
            <el-button type="primary" @click="saveFeedback">저장</el-button>
          </div>
        </div>

        <!-- 읽기 모드 -->
        <div v-else>
          <div v-if="feedback.instructorFeedback">
            <div v-if="isTeacherView" style="margin-bottom: 12px">
              <el-tag type="success">{{ feedback.feedbackAuthor || '선생님' }}</el-tag>
            </div>
            <div
              :style="{
                background: 'var(--student-background)',
                padding: '20px',
                borderRadius: '8px',
                lineHeight: '1.8',
                fontSize: textFontSize,
                color: 'var(--student-ink)',
                whiteSpace: 'pre-wrap',
              }"
            >
              {{ feedback.instructorFeedback }}
            </div>
          </div>
          <el-empty v-else description="아직 개별 피드백이 없습니다" :image-size="80">
            <template #image>
              <el-icon size="80" color="var(--student-text-disabled)"><ChatDotRound /></el-icon>
            </template>
          </el-empty>
        </div>
      </el-card>
    </div>

    <el-empty v-else-if="!loading" description="오늘 수업이 없습니다" :image-size="120" />
  </div>
</template>

<style scoped>
.el-card {
  border-radius: 8px;
}

.el-descriptions :deep(.el-descriptions__label) {
  font-weight: 600;
}

.student-feedback {
  display: grid;
  gap: 20px;
  padding-bottom: 28px;
}
.feedback-selector--student {
  display: grid;
  min-width: 0;
  gap: 16px;
}
.feedback-page-header {
  margin: 0;
}
.feedback-page-header .student-page__title {
  margin: 0 0 7px !important;
}
.feedback-selector__date {
  margin: 0;
  color: var(--student-muted);
}
.feedback-selector__control {
  width: 100%;
  min-width: 0;
}
.student-feedback :deep(.el-select__wrapper) {
  min-height: 50px;
  border-radius: 13px;
  box-shadow: 0 0 0 1px var(--student-border) inset;
}
.student-feedback > .el-card,
.student-feedback > div > .el-card,
.student-feedback > div > .el-row .el-card {
  border: 1px solid var(--student-border);
  border-radius: 18px;
  box-shadow: var(--student-shadow-sm);
}
.student-feedback :deep(.el-card__header) {
  padding: 17px 18px;
  border-bottom-color: var(--student-border);
}
.student-feedback :deep(.el-card__body) {
  padding: 18px;
}
.student-feedback :deep(.el-alert) {
  border-radius: 14px;
}
.student-feedback :deep(.el-descriptions__body) {
  overflow: hidden;
  border-radius: 12px;
}
.student-feedback :deep(.el-descriptions__label) {
  width: 92px;
  color: var(--student-muted);
  background: var(--student-surface-soft) !important;
}
.student-feedback :deep(.el-row) {
  row-gap: 16px;
  margin-bottom: 0 !important;
}
.student-feedback :deep(.el-textarea__inner) {
  min-height: 116px !important;
  border-radius: 13px;
  font-size: 15px;
  line-height: 1.6;
}
@media (max-width: 767px) {
  .student-feedback :deep(.el-row) {
    margin-right: 0 !important;
    margin-left: 0 !important;
  }
  .student-feedback :deep(.el-col) {
    padding-right: 0 !important;
    padding-left: 0 !important;
  }
  .student-feedback :deep(.el-card__body) {
    padding: 16px;
  }
  .student-feedback :deep(.el-table) {
    font-size: 13px !important;
  }
}
</style>
