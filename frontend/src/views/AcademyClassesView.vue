<script setup lang="ts">
import { ref, computed, onMounted } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { academyClassAPI, academyAPI, type AcademyClass, type Academy } from '../api/client'
import { usePagination } from '../composables/usePagination'

import { useAuthStore } from '@/stores/auth'

const auth = useAuthStore()
const owners = ref<{ id: number; name: string }[]>([])
const router = useRouter()
const loading = ref(false)
const academyClasses = ref<AcademyClass[]>([])
const academies = ref<Academy[]>([])
const searchQuery = ref('')
const statusFilter = ref<'ACTIVE' | 'ENDED' | 'ALL'>('ACTIVE')
const dialogVisible = ref(false)
const editMode = ref(false)
const currentClass = ref<AcademyClass>({ name: '', academyId: undefined })
const { currentPage, pageSize } = usePagination('academy-classes-view')

const filteredData = computed(() => {
  let classes = academyClasses.value
  if (statusFilter.value === 'ACTIVE') {
    classes = classes.filter(cls => !cls.ended)
  } else if (statusFilter.value === 'ENDED') {
    classes = classes.filter(cls => cls.ended)
  }
  if (!searchQuery.value) return classes
  return classes.filter(cls =>
    (cls.name || '').toLowerCase().includes(searchQuery.value.toLowerCase()) ||
    (cls.academyName || '').toLowerCase().includes(searchQuery.value.toLowerCase())
  )
})

const tableData = computed(() => {
  const start = (currentPage.value - 1) * pageSize.value
  const end = start + pageSize.value
  return filteredData.value.slice(start, end)
})

const totalItems = computed(() => filteredData.value.length)

const fetchAcademyClasses = async () => {
  loading.value = true
  try {
    const response = await academyClassAPI.getAcademyClasses({ size: 10000, includeEnded: true })
    academyClasses.value = response.data.content || response.data
  } catch (error) {
    ElMessage.error('반 목록을 불러오는데 실패했습니다.')
  } finally {
    loading.value = false
  }
}

const fetchAcademies = async () => {
  try {
    const response = await academyAPI.getAcademies({ size: 10000 })
    academies.value = response.data.content || response.data
  } catch (error) {
    ElMessage.error('학원 목록을 불러오는데 실패했습니다.')
  }
}

const dayOfWeekOptions = [
  { label: '월요일', value: 'MONDAY' },
  { label: '화요일', value: 'TUESDAY' },
  { label: '수요일', value: 'WEDNESDAY' },
  { label: '목요일', value: 'THURSDAY' },
  { label: '금요일', value: 'FRIDAY' },
  { label: '토요일', value: 'SATURDAY' },
  { label: '일요일', value: 'SUNDAY' }
]

const openAddDialog = async () => {
  if (auth.isAssistant) {
    try {
      owners.value = (await academyClassAPI.ownerOptions()).data
      if (!owners.value.length) return ElMessage.warning('담당 가능한 선생님이 없습니다.')
    } catch {
      return ElMessage.error('담당 선생님 목록을 불러오지 못했습니다.')
    }
  }
  editMode.value = false
  currentClass.value = { name: '', academyId: auth.activeAcademyId ?? undefined, clinicDayOfWeek: undefined, clinicTime: undefined }
  dialogVisible.value = true
}

const openEditDialog = (cls: AcademyClass) => {
  editMode.value = true
  currentClass.value = { ...cls }
  dialogVisible.value = true
}

const handleSubmit = async () => {
  if (auth.isAssistant && !currentClass.value.ownerTeacherId) {
    ElMessage.warning('담당 선생님을 선택해 주세요.')
    return
  }
  if (!currentClass.value.academyId) {
    ElMessage.error('학원을 선택해주세요.')
    return
  }

  try {
    if (editMode.value && currentClass.value.id) {
      await academyClassAPI.updateAcademyClass(currentClass.value.id, currentClass.value)
      ElMessage.success('반 정보가 수정되었습니다.')
    } else {
      await academyClassAPI.createAcademyClass(currentClass.value)
      ElMessage.success('반이 추가되었습니다.')
    }
    dialogVisible.value = false
    fetchAcademyClasses()
  } catch (error) {
    ElMessage.error('작업을 완료할 수 없습니다.')
  }
}

const handleDelete = async (cls: AcademyClass) => {
  if (!cls.id) return

  try {
    await ElMessageBox.confirm(
      `${cls.name} 반을 삭제하시겠습니까?`,
      '삭제 확인',
      {
        confirmButtonText: '삭제',
        cancelButtonText: '취소',
        type: 'warning',
      }
    )

    await academyClassAPI.deleteAcademyClass(cls.id)
    ElMessage.success('반이 삭제되었습니다.')
    fetchAcademyClasses()
  } catch (error) {
    if (error !== 'cancel') {
      ElMessage.error('삭제에 실패했습니다.')
    }
  }
}

const handleEnd = async (cls: AcademyClass) => {
  if (!cls.id) return

  try {
    await ElMessageBox.confirm(
      `${cls.name} 반을 종강 처리하시겠습니까? 학생·수업·시험 이력은 그대로 보존됩니다.`,
      '종강 확인',
      {
        confirmButtonText: '종강 처리',
        cancelButtonText: '취소',
        type: 'warning',
      }
    )
    await academyClassAPI.endAcademyClass(cls.id)
    ElMessage.success('종강 처리되었습니다.')
    fetchAcademyClasses()
  } catch (error) {
    if (error !== 'cancel') ElMessage.error('종강 처리에 실패했습니다.')
  }
}

const handleReopen = async (cls: AcademyClass) => {
  if (!cls.id) return

  try {
    await ElMessageBox.confirm(
      `${cls.name} 반을 다시 운영 상태로 전환하시겠습니까?`,
      '반 재개 확인',
      {
        confirmButtonText: '운영 재개',
        cancelButtonText: '취소',
        type: 'info',
      }
    )
    await academyClassAPI.reopenAcademyClass(cls.id)
    ElMessage.success('반 운영을 재개했습니다.')
    fetchAcademyClasses()
  } catch (error) {
    if (error !== 'cancel') ElMessage.error('반 재개에 실패했습니다.')
  }
}

const formatEndedAt = (endedAt?: string | null) => {
  if (!endedAt) return '-'
  return new Intl.DateTimeFormat('ko-KR', { dateStyle: 'medium' }).format(new Date(endedAt))
}

const navigateToLessons = (cls: AcademyClass) => {
  router.push(`/lessons?academyId=${cls.academyId}&classId=${cls.id}`)
}

onMounted(() => {
  fetchAcademyClasses()
  fetchAcademies()
})
</script>

<template>
  <div class="teacher-view">
    <!-- Header -->
    <el-card shadow="never" style="margin-bottom: 24px">
      <div style="display: flex; justify-content: space-between; align-items: center">
        <div>
          <h1 style="margin: 0; font-size: 28px; font-weight: 600; color: #303133; display: flex; align-items: center; gap: 12px">
            <el-icon size="32" color="#409eff">
              <Grid />
            </el-icon>
            반 관리
          </h1>
          <p style="margin: 8px 0 0; color: #909399">학원별 반 정보를 관리합니다</p>
        </div>
        <div style="display: flex; gap: 12px">
          <el-radio-group v-model="statusFilter">
            <el-radio-button label="ACTIVE">운영 중</el-radio-button>
            <el-radio-button label="ENDED">종강</el-radio-button>
            <el-radio-button label="ALL">전체</el-radio-button>
          </el-radio-group>
          <el-input
            v-model="searchQuery"
            placeholder="반명 또는 학원명 검색"
            clearable
            style="width: 250px"
          >
            <template #prefix>
              <el-icon><Search /></el-icon>
            </template>
          </el-input>
          <el-button type="primary" @click="openAddDialog">
            <el-icon style="margin-right: 8px"><Plus /></el-icon>
            반 추가
          </el-button>
        </div>
      </div>
    </el-card>

    <!-- Table -->
    <el-card shadow="never">
      <el-table
        :data="tableData"
        v-loading="loading"
        style="width: 100%"
      >
        <el-table-column prop="id" label="ID" width="80" />
        <el-table-column prop="academyName" label="학원" width="150" />
        <el-table-column prop="name" label="반명" />
        <el-table-column label="상태" width="110" align="center">
          <template #default="{ row }">
            <el-tag :type="row.ended ? 'info' : 'success'">
              {{ row.ended ? '종강' : '운영 중' }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column label="종강일" width="150" align="center">
          <template #default="{ row }">{{ formatEndedAt(row.endedAt) }}</template>
        </el-table-column>
        <el-table-column label="작업" width="360" align="center">
          <template #default="{ row }">
            <el-button size="small" type="info" @click="navigateToLessons(row)">
              <el-icon style="margin-right: 4px"><Calendar /></el-icon>
              수업 보기
            </el-button>
            <el-button v-if="!auth.isAssistant && !row.ended" size="small" @click="openEditDialog(row)">수정</el-button>
            <el-button v-if="!row.ended" size="small" type="warning" @click="handleEnd(row)">종강</el-button>
            <el-button v-else size="small" type="success" plain @click="handleReopen(row)">운영 재개</el-button>
            <el-button v-if="!auth.isAssistant && !row.ended" size="small" type="danger" @click="handleDelete(row)">삭제</el-button>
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
          layout="sizes, prev, pager, next, jumper"
          background
        />
      </div>
    </el-card>

    <el-dialog
      v-model="dialogVisible"
      :title="editMode ? '반 수정' : '반 추가'"
      width="500px"
    >
      <el-form :model="currentClass" label-width="120px">
        <el-form-item label="학원">
          <el-select
            v-model="currentClass.academyId"
            :disabled="auth.isAssistant"
            placeholder="학원을 선택하세요"
            style="width: 100%"
          >
            <el-option
              v-for="academy in academies"
              :key="academy.id"
              :label="academy.name"
              :value="academy.id"
            />
          </el-select>
        </el-form-item>
        <el-form-item v-if="auth.isAssistant && !editMode" label="담당 선생님" required>
          <el-select v-model="currentClass.ownerTeacherId" placeholder="담당 선생님 선택">
            <el-option v-for="teacher in owners" :key="teacher.id" :label="teacher.name" :value="teacher.id" />
          </el-select>
          <small>새 반에 조교로 자동 배정됩니다.</small>
        </el-form-item>
        <el-form-item label="반명">
          <el-input v-model="currentClass.name" placeholder="반명을 입력하세요" />
        </el-form-item>
        <el-divider content-position="left">
          <span style="color: #909399; font-size: 14px">클리닉 설정</span>
        </el-divider>
        <el-form-item label="클리닉 요일">
          <el-select
            v-model="currentClass.clinicDayOfWeek"
            placeholder="요일 선택 (선택사항)"
            style="width: 100%"
            clearable
          >
            <el-option
              v-for="option in dayOfWeekOptions"
              :key="option.value"
              :label="option.label"
              :value="option.value"
            />
          </el-select>
        </el-form-item>
        <el-form-item label="클리닉 시간">
          <el-time-picker
            v-model="currentClass.clinicTime"
            placeholder="시간 선택 (선택사항)"
            format="HH:mm"
            value-format="HH:mm:ss"
            style="width: 100%"
            clearable
          />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="dialogVisible = false">취소</el-button>
        <el-button type="primary" @click="handleSubmit">
          {{ editMode ? '수정' : '추가' }}
        </el-button>
      </template>
    </el-dialog>
  </div>
</template>
