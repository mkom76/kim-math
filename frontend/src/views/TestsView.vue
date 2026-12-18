<script setup lang="ts">
import { ref, computed, onMounted, onUnmounted, watch } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { Plus, Refresh, Search } from '@element-plus/icons-vue'
import { testAPI, academyAPI, academyClassAPI, type Test, type Academy, type AcademyClass } from '../api/client'
import { usePagination } from '../composables/usePagination'
import { useAuthStore } from '@/stores/auth'
import ExamPdfImportDialog from '@/components/ExamPdfImportDialog.vue'

const router = useRouter()
const authStore = useAuthStore()
const loading = ref(false)
const tests = ref<Test[]>([])
const academies = ref<Academy[]>([])
const allClasses = ref<AcademyClass[]>([])
const searchQuery = ref('')
const dialogVisible = ref(false)
const pdfVisible = ref(false)
const pdfImportId = ref<string | null>(null)
const openPdf = (id: string | null = null) => { pdfImportId.value = id; pdfVisible.value = true }
const editMode = ref(false)
const creationMode = ref<'blank' | 'copy'>('blank')
const sourceClassId = ref<number>()
const sourceTestId = ref<number>()
const submitting = ref(false)
const currentTest = ref<Test>({ title: '', academyId: undefined, classId: undefined })
const questionCountInput = ref(10)
const { currentPage, pageSize } = usePagination('tests-view')

const availableClasses = computed(() => {
  if (!currentTest.value.academyId) return []
  return allClasses.value.filter(cls => cls.academyId === currentTest.value.academyId)
})

const sourceClasses = computed(() => allClasses.value.filter(cls =>
  cls.academyId === authStore.activeAcademyId &&
  tests.value.some(test => test.classId === cls.id)
))

const availableSourceTests = computed(() => {
  if (!sourceClassId.value) return []
  return tests.value.filter(test => test.classId === sourceClassId.value)
})

const filteredData = computed(() => {
  if (!searchQuery.value) return tests.value
  return tests.value.filter(test =>
    (test.title || '').toLowerCase().includes(searchQuery.value.toLowerCase()) ||
    (test.academyName || '').toLowerCase().includes(searchQuery.value.toLowerCase()) ||
    (test.className || '').toLowerCase().includes(searchQuery.value.toLowerCase())
  )
})

const tableData = computed(() => {
  const start = (currentPage.value - 1) * pageSize.value
  const end = start + pageSize.value
  return filteredData.value.slice(start, end)
})

const totalItems = computed(() => filteredData.value.length)

watch(() => currentTest.value.academyId, () => {
  if (!editMode.value) currentTest.value.classId = undefined
})

const compact = ref(false)
const narrowScreen = window.matchMedia('(max-width: 760px)')
const updateLayout = () => { compact.value = narrowScreen.matches }
onMounted(() => {
  updateLayout()
  narrowScreen.addEventListener('change', updateLayout)
})
onUnmounted(() => narrowScreen.removeEventListener('change', updateLayout))

const showArchived = ref(false)
let requestId = 0
const fetchTests = async () => {
  const current = ++requestId
  loading.value = true
  try {
    const response = await testAPI.getTests({ size: 10000, archived: showArchived.value })
    if (current !== requestId) return
    tests.value = response.data.content || response.data
  } catch (error) {
    if (current === requestId) ElMessage.error('시험 목록을 불러오지 못했습니다.')
  } finally {
    if (current === requestId) loading.value = false
  }
}

watch(showArchived, () => {
  currentPage.value = 1
  tests.value = []
  fetchTests()
})
watch(totalItems, total => {
  currentPage.value = Math.min(currentPage.value, Math.max(1, Math.ceil(total / pageSize.value)))
})

const setArchived = async (row: Test) => {
  if (!row.id) return
  const hide = !row.archived
  try {
    if (hide) {
      await ElMessageBox.confirm(
        `‘${row.title}’ 시험을 기본 목록과 새 수업 배정 목록에서 숨깁니다. 기존 수업, 성적과 오답노트 기록은 유지됩니다. 학생에게 공개된 성적도 그대로 보입니다.`,
        '시험 숨기기', { confirmButtonText: '숨기기', cancelButtonText: '취소' }
      )
    }
    await testAPI.setArchived(row.id, hide)
    ElMessage.success(hide ? '시험을 숨겼습니다.' : '기본 목록에 다시 표시했습니다.')
    await fetchTests()
  } catch (error) {
    if (error !== 'cancel' && error !== 'close') {
      ElMessage.error((error as any).response?.data?.message || '표시 상태를 변경하지 못했습니다.')
    }
  }
}

const fetchAcademies = async () => {
  try {
    const response = await academyAPI.getAcademies({ size: 10000 })
    academies.value = response.data.content || response.data
  } catch {
    ElMessage.error('학원 목록을 불러오는데 실패했습니다.')
  }
}

const fetchClasses = async () => {
  try {
    const response = await academyClassAPI.getAcademyClasses({ size: 10000 })
    allClasses.value = response.data.content || response.data
  } catch {
    ElMessage.error('반 목록을 불러오는데 실패했습니다.')
  }
}

const openAddDialog = () => {
  editMode.value = false
  creationMode.value = 'blank'
  sourceClassId.value = undefined
  sourceTestId.value = undefined
  currentTest.value = {
    title: '',
    academyId: authStore.activeAcademyId ?? undefined,
    classId: undefined
  }
  questionCountInput.value = 10
  dialogVisible.value = true
}

watch(sourceClassId, () => {
  sourceTestId.value = undefined
})

watch(sourceTestId, (id) => {
  if (!id) return
  const source = tests.value.find(test => test.id === id)
  if (source) currentTest.value.title = source.title
})

const openEditDialog = (test: Test) => {
  editMode.value = true
  currentTest.value = { ...test }
  dialogVisible.value = true
}

const handleSubmit = async () => {
  if (!currentTest.value.academyId || !currentTest.value.classId) {
    ElMessage.error('학원과 반을 선택해주세요.')
    return
  }

  if (!editMode.value && creationMode.value === 'copy' && !sourceTestId.value) {
    ElMessage.error('가져올 시험을 선택해주세요.')
    return
  }

  submitting.value = true
  try {
    if (editMode.value && currentTest.value.id) {
      await testAPI.updateTest(currentTest.value.id, currentTest.value)
      ElMessage.success('시험 정보가 수정되었습니다.')
      dialogVisible.value = false
      fetchTests()
    } else if (creationMode.value === 'copy' && sourceTestId.value) {
      const response = await testAPI.copyTest(sourceTestId.value, {
        targetClassId: currentTest.value.classId,
        title: currentTest.value.title
      })
      ElMessage.success('시험과 문항을 복사했습니다.')
      dialogVisible.value = false
      await fetchTests()
      router.push(`/tests/${response.data.id}/answers`)
    } else {
      // 시험 생성
      const response = await testAPI.createTest(currentTest.value)
      const newTestId = response.data.id

      // 배점 계산
      const basePoints = Math.floor((100 / questionCountInput.value) * 10) / 10
      let usedPoints = 0

      // 문제 수만큼 빈 문제 자동 생성
      for (let i = 1; i <= questionCountInput.value; i++) {
        let points = basePoints

        // 마지막 문제에 남은 점수 할당
        if (i === questionCountInput.value) {
          points = Math.round((100 - usedPoints) * 10) / 10
        } else {
          usedPoints += basePoints
        }

        await testAPI.addQuestion(newTestId, {
          number: i,
          answer: '',
          points: points,
          questionType: 'OBJECTIVE'
        })
      }

      ElMessage.success(`시험이 추가되고 ${questionCountInput.value}개의 문제가 생성되었습니다.`)
      dialogVisible.value = false
      fetchTests()

      // 정답 관리 페이지로 이동
      router.push(`/tests/${newTestId}/answers`)
    }
  } catch {
    ElMessage.error('작업을 완료할 수 없습니다.')
  } finally {
    submitting.value = false
  }
}

const handleDelete = async (test: Test) => {
  if (!test.id) return

  try {
    await ElMessageBox.confirm(
      test.pdfImportId
        ? `‘${test.title}’ 시험과 문항, 원본 PDF 및 해설이 영구 삭제됩니다. 삭제하면 복구할 수 없습니다.`
        : `${test.title} 시험을 삭제하시겠습니까?`,
      '삭제 확인',
      {
        confirmButtonText: '삭제',
        cancelButtonText: '취소',
        type: 'warning',
      }
    )

    await testAPI.deleteTest(test.id)
    ElMessage.success('시험이 삭제되었습니다.')
    fetchTests()
  } catch (error) {
    if (error !== 'cancel' && error !== 'close') {
      ElMessage.error((error as any).response?.data?.message || '삭제에 실패했습니다.')
      if (test.pdfImportId) await fetchTests()
    }
  }
}

const navigateToAnswers = (testId: number) => {
  router.push(`/tests/${testId}/answers`)
}

const navigateToDetail = (testId: number) => {
  router.push(`/tests/${testId}`)
}

onMounted(() => {
  fetchTests()
  fetchAcademies()
  fetchClasses()
})
</script>

<template>
  <div class="teacher-view">
    <!-- Header -->
    <el-card shadow="never" style="margin-bottom: 24px">
      <div style="display: flex; flex-wrap: wrap; gap: 14px; justify-content: space-between; align-items: center">
        <div>
          <h1 style="margin: 0; font-size: 28px; font-weight: 600; color: #303133; display: flex; align-items: center; gap: 12px">
            <el-icon size="32" color="#67c23a">
              <Document />
            </el-icon>
            시험 관리
          </h1>
          <p style="margin: 8px 0 0; color: #909399">시험을 생성하고 관리합니다</p>
        </div>
        <div v-if="!showArchived" style="display: flex; flex-wrap: wrap; gap: 8px">
          <el-button v-if="!authStore.isAssistant" type="success" @click="openPdf()" size="large">PDF로 시험 등록</el-button>
          <el-button type="primary" @click="openAddDialog" :icon="Plus" size="large">
            시험 추가
          </el-button>
        </div>
      </div>
    </el-card>

    <!-- Search and Filters -->
    <el-card shadow="never" style="margin-bottom: 24px">
      <el-radio-group v-model="showArchived" aria-label="시험 표시 범위" style="margin-bottom: 14px">
        <el-radio-button :value="false">기본 목록</el-radio-button>
        <el-radio-button :value="true">숨긴 시험</el-radio-button>
      </el-radio-group>
      <el-row :gutter="16" align="middle">
        <el-col :span="8" :xs="15">
          <el-input
            v-model="searchQuery"
            placeholder="시험명, 학원, 반으로 검색"
            :prefix-icon="Search"
            clearable
            size="large"
          />
        </el-col>
        <el-col :span="4" :xs="9">
          <el-button @click="fetchTests" :icon="Refresh" size="large">
            새로고침
          </el-button>
        </el-col>
      </el-row>
    </el-card>

    <!-- Tests Table -->
    <el-card shadow="never">
      <el-table
        :data="tableData"
        :empty-text="searchQuery ? '검색 결과가 없습니다.' : showArchived ? '숨긴 시험이 없습니다.' : '등록된 시험이 없습니다.'"
        v-loading="loading"
        style="width: 100%"
        stripe
      >
        <el-table-column v-if="!compact" prop="title" label="시험명" min-width="220">
          <template #default="{ row }">
            <div
              style="display: flex; align-items: center; gap: 8px; cursor: pointer"
              @click="navigateToDetail(row.id)"
            >
              <el-icon color="#67c23a">
                <Document />
              </el-icon>
              <span style="font-weight: 500; color: #409eff">{{ row.title }}</span>
            </div>
            <el-button v-if="row.pdfImportId && !authStore.isAssistant" text size="small" @click="openPdf(row.pdfImportId)">PDF·인식 결과</el-button>
          </template>
        </el-table-column>

        <el-table-column v-if="!compact" prop="questionCount" label="문제 수" width="100" align="center">
          <template #default="{ row }">
            <el-tag size="small" type="info">{{ row.questionCount || 0 }}문제</el-tag>
          </template>
        </el-table-column>

        <el-table-column v-if="!compact" prop="academyName" label="학원" width="150">
          <template #default="{ row }">
            <div style="display: flex; align-items: center; gap: 8px">
              <el-icon color="#67c23a">
                <OfficeBuilding />
              </el-icon>
              {{ row.academyName }}
            </div>
          </template>
        </el-table-column>

        <el-table-column v-if="!compact" prop="className" label="반" width="150">
          <template #default="{ row }">
            <el-tag type="success">{{ row.className }}</el-tag>
          </template>
        </el-table-column>

        <el-table-column v-if="!compact" label="등록일" width="150">
          <template #default="{ row }">
            <div style="display: flex; align-items: center; gap: 8px">
              <el-icon color="#909399">
                <Calendar />
              </el-icon>
              <span style="font-size: 13px">
                {{ row.createdAt ? new Date(row.createdAt).toLocaleDateString('ko-KR') : '-' }}
              </span>
            </div>
          </template>
        </el-table-column>

        <el-table-column :label="compact ? '시험명 · 관리' : '관리'" :width="compact ? undefined : 228" :fixed="compact ? false : 'right'">
          <template #default="{ row }">
            <div v-if="compact" class="exam-summary">
              <button class="exam-title" @click="navigateToDetail(row.id)">{{ row.title }}</button>
              <span>{{ row.academyName }} · {{ row.className }} · {{ row.questionCount || 0 }}문제</span>
              <span v-if="row.createdAt">{{ new Date(row.createdAt).toLocaleDateString('ko-KR') }} 등록</span>
              <el-button v-if="row.pdfImportId && !authStore.isAssistant" link type="primary" @click="openPdf(row.pdfImportId)">PDF·인식 결과</el-button>
            </div>
            <el-tooltip v-if="!row.archived" content="정답 관리" placement="top">
              <el-button
                size="small"
                type="warning"
                circle
                aria-label="정답 관리"
                @click="navigateToAnswers(row.id)"
              >
                <el-icon><EditPen /></el-icon>
              </el-button>
            </el-tooltip>
            <el-tooltip v-if="!row.archived" content="수정" placement="top">
              <el-button
                size="small"
                type="primary"
                circle
                aria-label="수정"
                @click="openEditDialog(row)"
              >
                <el-icon><Edit /></el-icon>
              </el-button>
            </el-tooltip>
            <el-button v-if="row.pdfImportId && row.pdfManageable" size="small" @click="setArchived(row)">
              {{ row.archived ? '다시 표시' : '숨기기' }}
            </el-button>
            <el-tooltip v-if="!row.archived && (!row.pdfImportId || row.pdfManageable)"
              :content="row.pdfDeletionBlockedReason || '삭제'" placement="top">
              <span style="margin-left: 10px">
                <el-button size="small" type="danger" circle aria-label="삭제"
                  :disabled="Boolean(row.pdfImportId && !row.pdfDeletable)" @click="handleDelete(row)">
                  <el-icon><Delete /></el-icon>
                </el-button>
              </span>
            </el-tooltip>
          </template>
        </el-table-column>
      </el-table>

      <div style="margin-top: 16px; display: flex; justify-content: space-between; align-items: center">
        <span style="color: #909399; font-size: 14px">
          전체 {{ totalItems }}개
        </span>
        <el-pagination
          v-model:current-page="currentPage"
          v-model:page-size="pageSize"
          :page-sizes="[10, 20, 50, 100]"
          :total="totalItems"
          :layout="compact ? 'prev, pager, next' : 'sizes, prev, pager, next, jumper'"
          :pager-count="compact ? 5 : 7"
          :size="compact ? 'small' : 'default'"
          background
        />
      </div>
    </el-card>

    <!-- Add/Edit Dialog -->
    <el-dialog
      v-model="dialogVisible"
      :title="editMode ? '시험 정보 수정' : '새 시험 추가'"
      width="600px"
      :before-close="() => dialogVisible = false"
    >
      <el-form
        :model="currentTest"
        label-width="100px"
        label-position="left"
      >
        <el-form-item v-if="!editMode" label="생성 방식">
          <el-radio-group v-model="creationMode">
            <el-radio-button value="blank">새로 만들기</el-radio-button>
            <el-radio-button value="copy">기존 시험 복사</el-radio-button>
          </el-radio-group>
        </el-form-item>

        <template v-if="!editMode && creationMode === 'copy'">
          <el-alert
            title="담당하고 있는 반의 시험에서 문항과 정답, 배점을 가져옵니다. 학생 제출과 성적은 복사되지 않습니다."
            type="info"
            :closable="false"
            show-icon
            style="margin-bottom: 18px"
          />

          <el-form-item label="원본 반" required>
            <el-select
              v-model="sourceClassId"
              placeholder="시험을 가져올 반을 선택하세요"
              filterable
              style="width: 100%"
            >
              <el-option
                v-for="cls in sourceClasses"
                :key="cls.id"
                :label="cls.name"
                :value="cls.id"
              />
            </el-select>
          </el-form-item>

          <el-form-item label="원본 시험" required>
            <el-select
              v-model="sourceTestId"
              placeholder="가져올 시험을 선택하세요"
              :disabled="!sourceClassId"
              filterable
              style="width: 100%"
            >
              <el-option
                v-for="test in availableSourceTests"
                :key="test.id"
                :label="`${test.title} (${test.questionCount || 0}문제)`"
                :value="test.id"
              />
            </el-select>
          </el-form-item>
        </template>

        <el-form-item label="시험명" required>
          <el-input
            v-model="currentTest.title"
            placeholder="시험명을 입력하세요"
          />
        </el-form-item>

        <el-form-item label="학원" required>
          <el-select
            v-model="currentTest.academyId"
            placeholder="학원을 선택하세요"
            style="width: 100%"
            disabled
          >
            <el-option
              v-for="academy in academies"
              :key="academy.id"
              :label="academy.name"
              :value="academy.id"
            />
          </el-select>
        </el-form-item>

        <el-form-item :label="creationMode === 'copy' && !editMode ? '대상 반' : '반'" required>
          <el-select
            v-model="currentTest.classId"
            placeholder="반을 선택하세요"
            :disabled="!currentTest.academyId || Boolean(currentTest.pdfImportId)"
            style="width: 100%"
          >
            <el-option
              v-for="cls in availableClasses"
              :key="cls.id"
              :label="cls.name"
              :value="cls.id"
            />
          </el-select>
        </el-form-item>

        <el-form-item v-if="!editMode && creationMode === 'blank'" label="문제 수" required>
          <el-input-number
            v-model="questionCountInput"
            :min="1"
            :max="100"
            style="width: 100%"
          />
          <div style="margin-top: 8px; font-size: 12px; color: #909399">
            시험 생성 후 자동으로 {{questionCountInput}}개의 빈 문제가 추가됩니다
          </div>
        </el-form-item>
      </el-form>

      <template #footer>
        <span>
          <el-button @click="dialogVisible = false">취소</el-button>
          <el-button
            type="primary"
            @click="handleSubmit"
            :loading="submitting"
            :disabled="!currentTest.title || !currentTest.academyId || !currentTest.classId || (!editMode && creationMode === 'copy' && !sourceTestId)"
          >
            {{ editMode ? '수정' : creationMode === 'copy' ? '복사하기' : '추가' }}
          </el-button>
        </span>
      </template>
    </el-dialog>
    <ExamPdfImportDialog v-if="pdfVisible" v-model:visible="pdfVisible" :classes="allClasses" :academy-id="authStore.activeAcademyId" :import-id="pdfImportId" @saved="fetchTests" />
  </div>
</template>

<style scoped>
.exam-summary {
  display: grid;
  justify-items: start;
  gap: 4px;
  margin: 4px 0 12px;
  font-size: 13px;
}

.exam-title {
  padding: 0;
  border: 0;
  background: transparent;
  color: var(--el-color-primary);
  font-size: 16px;
  font-weight: 600;
  text-align: left;
  overflow-wrap: anywhere;
  cursor: pointer;
}

.el-card {
  border-radius: 8px;
}

.el-table {
  border-radius: 8px;
  overflow: hidden;
}

.el-button-group .el-button {
  margin: 0 2px;
}
</style>
