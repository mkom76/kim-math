<script setup lang="ts">
import { ref, computed, onMounted, watch } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { Plus, Refresh, Search, User, UserFilled } from '@element-plus/icons-vue'
import {
  studentAPI,
  academyAPI,
  academyClassAPI,
  type Student,
  type Academy,
  type AcademyClass,
  type StudentCreateResponse,
  type GuardianConsentLink,
} from '../api/client'
import { usePagination } from '../composables/usePagination'
import { useAuthStore } from '@/stores/auth'
import GuardianContactsDialog from '../components/GuardianContactsDialog.vue'
import { maskContact } from '../components/guardianContacts'
import StudentBulkImportDialog from '../components/StudentBulkImportDialog.vue'
import StudentEnrollmentDialog from '../components/StudentEnrollmentDialog.vue'
import StudentAccountMergeDialog from '../components/StudentAccountMergeDialog.vue'
import StudentPrivacyDialog from '../components/StudentPrivacyDialog.vue'
import GuardianInvitationDialog from '../components/GuardianInvitationDialog.vue'
import KakaoUnlinkDialog from '../components/KakaoUnlinkDialog.vue'

const router = useRouter()
const authStore = useAuthStore()

const loading = ref(false)
const students = ref<Student[]>([])
const inviteStudent = ref<Student | null>(null)
const canInviteGuardian = (student: Student) =>
  authStore.role === 'TEACHER' && student.academyId === authStore.activeAcademyId &&
  student.status === 'ACTIVE' && !student.withdrawnAt &&
  (authStore.isAdmin || (authStore.activeRole === 'TEACHER' &&
    student.enrollments?.some(enrollment => enrollment.canInviteGuardian)))

const academies = ref<Academy[]>([])
const allClasses = ref<AcademyClass[]>([])
const searchQuery = ref('')
const dialogVisible = ref(false)
const bulkDialogVisible = ref(false)
const enrollmentDialogVisible = ref(false)
const accountMergeDialogVisible = ref(false)
const privacyDialogVisible = ref(false)
const privacyStudent = ref<Student | null>(null)
const kakaoUnlinkDialogVisible = ref(false)
const enrollmentStudent = ref<Student | null>(null)
const consentDialogVisible = ref(false)
const createdConsent = ref<StudentCreateResponse | null>(null)
const editMode = ref(false)
const currentStudent = ref<Student>({ name: '', grade: '', school: '', academyId: undefined, classId: undefined })
const { currentPage, pageSize } = usePagination('students-view')

const availableClasses = computed(() => {
  if (!currentStudent.value.academyId) return []
  return allClasses.value.filter(cls => cls.academyId === currentStudent.value.academyId && !cls.ended && !cls.endedAt)
})

const bulkCandidateClasses = computed(() =>
  allClasses.value.filter(c => c.academyId === authStore.activeAcademyId && !c.ended && !c.endedAt)
)
const existingStudentNames = computed(() => students.value.map(s => s.name))

const replacementLinks = ref<GuardianConsentLink[]>([])
const origin = window.location.origin
const contactDialogOpen = ref(false)
const contactStudent = ref<Student | null>(null)
const onlyMissing = ref(false)
const canEditContacts = computed(() => authStore.role === 'TEACHER' &&
  (authStore.isAdmin || authStore.activeRole === 'TEACHER'))

const openContacts = (student: Student | null) => {
  inviteStudent.value = null
  contactStudent.value = student
  contactDialogOpen.value = true
}

const closeContacts = () => {
  contactDialogOpen.value = false
  contactStudent.value = null
}

const contactsSaved = (links: GuardianConsentLink[]) => {
  closeContacts()
  replacementLinks.value = links
  fetchStudents()
}

watch(() => [authStore.activeAcademyId, authStore.activeRole, authStore.userId], () => {
  inviteStudent.value = null
  closeContacts()
  replacementLinks.value = []
})
watch([searchQuery, onlyMissing], () => { currentPage.value = 1 })

const searchResults = computed(() => {
  if (!searchQuery.value) return students.value
  return students.value.filter(student =>
    (student.name || '').toLowerCase().includes(searchQuery.value.toLowerCase()) ||
    (student.grade || '').toLowerCase().includes(searchQuery.value.toLowerCase()) ||
    (student.school || '').toLowerCase().includes(searchQuery.value.toLowerCase()) ||
    (student.academyName || '').toLowerCase().includes(searchQuery.value.toLowerCase()) ||
    (student.className || '').toLowerCase().includes(searchQuery.value.toLowerCase()) ||
    student.enrollments?.some(enrollment => enrollment.className.toLowerCase().includes(searchQuery.value.toLowerCase()))
  )
})

const missingContacts = computed(() => searchResults.value.filter(s => s.guardianContactVersion != null && !s.parentPhone))
const filteredData = computed(() => canEditContacts.value && onlyMissing.value ? missingContacts.value : searchResults.value)
const contactRows = computed(() => filteredData.value.filter(s => s.guardianContactVersion != null))

const tableData = computed(() => {
  const start = (currentPage.value - 1) * pageSize.value
  const end = start + pageSize.value
  return filteredData.value.slice(start, end)
})

const totalItems = computed(() => filteredData.value.length)
watch(totalItems, total => {
  currentPage.value = Math.min(currentPage.value, Math.max(1, Math.ceil(total / pageSize.value)))
})
const consentLink = computed(() =>
  createdConsent.value?.consentToken
    ? `${window.location.origin}/consent/${createdConsent.value.consentToken}`
    : ''
)
const canSubmitStudent = computed(() => {
  const student = currentStudent.value
  const commonFieldsPresent = Boolean(
    student.name && student.grade && student.school && student.academyId
  )
  if (!commonFieldsPresent) return false
  return editMode.value || Boolean(student.classId && student.parentName && student.parentPhone)
})

const currentClassNames = (student: Student) => student.enrollments
  ? student.enrollments.filter(enrollment => enrollment.status === 'ACTIVE' || enrollment.status === 'SCHEDULED').map(enrollment => enrollment.className)
  : student.className ? [student.className] : []

const openEnrollmentDialog = (student: Student) => {
  enrollmentStudent.value = student
  enrollmentDialogVisible.value = true
}

const openPrivacyDialog = (student: Student | null = null) => {
  privacyStudent.value = student
  privacyDialogVisible.value = true
}

watch(() => currentStudent.value.academyId, () => {
  currentStudent.value.classId = undefined
})

const fetchStudents = async () => {
  loading.value = true
  try {
    const response = await studentAPI.getStudents({ size: 10000 })
    students.value = response.data.content || response.data
  } catch (error) {
    ElMessage.error('학생 목록을 불러오는데 실패했습니다.')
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

const fetchClasses = async () => {
  try {
    const response = await academyClassAPI.getAcademyClasses({ size: 10000 })
    allClasses.value = response.data.content || response.data
  } catch (error) {
    ElMessage.error('반 목록을 불러오는데 실패했습니다.')
  }
}

const openAddDialog = () => {
  editMode.value = false
  currentStudent.value = {
    name: '',
    grade: '',
    school: '',
    parentName: '',
    parentPhone: '',
    contactPhone: '',
    academyId: authStore.activeAcademyId ?? undefined,
    classId: undefined
  }
  dialogVisible.value = true
}

const openEditDialog = (student: Student) => {
  editMode.value = true
  currentStudent.value = { ...student }
  dialogVisible.value = true
}

const handleSubmit = async () => {
  if (!currentStudent.value.academyId || (!editMode.value && !currentStudent.value.classId)) {
    ElMessage.error('학원과 반을 선택해주세요.')
    return
  }

  if (!editMode.value && (!currentStudent.value.parentName || !currentStudent.value.parentPhone)) {
    ElMessage.error('보호자 이름과 휴대폰을 입력해주세요.')
    return
  }

  if (currentStudent.value.pin && currentStudent.value.pin.length !== 4) {
    ElMessage.error('PIN은 4자리 숫자여야 합니다.')
    return
  }

  try {
    if (editMode.value && currentStudent.value.id) {
      const student = currentStudent.value
      await studentAPI.updateStudent(student.id!, {
        name: student.name,
        grade: student.grade,
        school: student.school,
        academyId: student.academyId,
      })

      // PIN이 입력된 경우 별도로 업데이트
      if (currentStudent.value.pin && currentStudent.value.pin.trim() !== '') {
        await studentAPI.resetPin(currentStudent.value.id, currentStudent.value.pin)
      }

      ElMessage.success('학생 정보가 수정되었습니다.')
    } else {
      const response = await studentAPI.createStudent({
        name: currentStudent.value.name,
        grade: currentStudent.value.grade,
        school: currentStudent.value.school,
        academyId: currentStudent.value.academyId,
        classId: currentStudent.value.classId!,
        parentName: currentStudent.value.parentName!,
        parentPhone: currentStudent.value.parentPhone!.replace(/[^0-9-]/g, ''),
        contactPhone: currentStudent.value.contactPhone?.replace(/[^0-9-]/g, ''),
      })
      createdConsent.value = { ...response.data, parentPhone: currentStudent.value.parentPhone }
      consentDialogVisible.value = true
      ElMessage.success(response.data.consentToken
        ? '학생이 추가되었습니다. 동의 링크와 첫 로그인 안내를 확인하세요.'
        : '학생이 추가되었습니다. 로그인 정보와 첫 로그인 동의 안내를 확인하세요.')
    }
    dialogVisible.value = false
    fetchStudents()
  } catch (error: any) {
    ElMessage.error(error.response?.data?.message || '작업을 완료할 수 없습니다.')
  }
}

const copyConsentLink = async () => {
  if (!consentLink.value) return
  try {
    await navigator.clipboard.writeText(consentLink.value)
    ElMessage.success('동의 링크가 클립보드에 복사되었습니다.')
  } catch {
    ElMessage.error('복사하지 못했습니다. 링크를 직접 선택해 복사해주세요.')
  }
}

const navigateToDetail = (studentId: number) => {
  router.push(`/students/${studentId}`)
}

onMounted(() => {
  fetchStudents()
  fetchAcademies()
  fetchClasses()
})
</script>

<template>
  <div class="teacher-view">
    <!-- Header -->
    <el-card shadow="never" style="margin-bottom: 24px">
      <div style="display: flex; justify-content: space-between; align-items: center; gap: 16px; flex-wrap: wrap">
        <div>
          <h1 style="margin: 0; font-size: 28px; font-weight: 600; color: #303133; display: flex; align-items: center; gap: 12px">
            <el-icon size="32" color="#409eff">
              <User />
            </el-icon>
            학생 관리
          </h1>
          <p style="margin: 8px 0 0; color: #909399">학생 정보를 등록하고 관리합니다</p>
        </div>
        <div class="student-actions">
          <el-button v-if="canEditContacts" :disabled="loading || !contactRows.length"
            data-test="bulk-contacts" @click="openContacts(null)" size="large">
            연락처 일괄 수정
          </el-button>
          <el-button
            v-if="authStore.isAdmin"
            @click="accountMergeDialogVisible = true"
            size="large"
          >
            중복 계정 정리
          </el-button>
          <el-button
            v-if="!authStore.isAssistant"
            @click="bulkDialogVisible = true"
            size="large"
          >
            일괄 등록
          </el-button>
          <el-button v-if="!authStore.isAssistant" type="primary" @click="openAddDialog" :icon="Plus" size="large">
            학생 추가
          </el-button>
        </div>
      </div>
    </el-card>

    <GuardianContactsDialog
      v-if="contactDialogOpen && canEditContacts"
      :student="contactStudent"
      :roster="contactRows"
      @close="closeContacts"
      @saved="contactsSaved"
    />

    <el-dialog v-if="replacementLinks.length" :model-value="true" title="새 보호자 동의 링크"
      width="min(540px, 94vw)" :close-on-click-modal="false" @close="replacementLinks = []">
      <p>대표 보호자가 변경되어 기존 동의 링크가 만료되었습니다. 아래 새 링크를 복사해 해당 보호자에게 전달해 주세요.</p>
      <div v-for="link in replacementLinks" :key="link.studentId">
        <p>{{ link.studentName }} · ID {{ link.studentId }}</p>
        <el-input :model-value="origin + '/consent/' + link.token" readonly @focus="($event.target as HTMLInputElement).select()" />
      </div>
      <template #footer><el-button type="primary" @click="replacementLinks = []">확인</el-button></template>
    </el-dialog>

    <StudentBulkImportDialog
      v-model:visible="bulkDialogVisible"
      :classes="bulkCandidateClasses"
      :existing-names="existingStudentNames"
      @imported="fetchStudents"
    />

    <StudentEnrollmentDialog
      v-model:visible="enrollmentDialogVisible"
      :student="enrollmentStudent"
      :classes="allClasses"
      :read-only="authStore.isAssistant"
      @updated="fetchStudents"
    />

    <StudentAccountMergeDialog
      v-model:visible="accountMergeDialogVisible"
      @merged="fetchStudents"
    />

    <StudentPrivacyDialog
      v-if="authStore.isAdmin"
      v-model:visible="privacyDialogVisible"
      :student="privacyStudent"
      @updated="fetchStudents"
    />

    <KakaoUnlinkDialog v-if="authStore.isAdmin" v-model:visible="kakaoUnlinkDialogVisible" />

    <GuardianInvitationDialog
      v-if="inviteStudent && canInviteGuardian(inviteStudent)"
      :student="inviteStudent"
      @register="openContacts"
      @close="inviteStudent = null"
    />

    <!-- Search and Filters -->
    <el-card shadow="never" style="margin-bottom: 24px">
      <el-row :gutter="16" align="middle">
        <el-col :xs="24" :sm="8">
          <el-input
            v-model="searchQuery"
            placeholder="학생명, 학년, 학교, 반으로 검색"
            :prefix-icon="Search"
            clearable
            size="large"
          />
        </el-col>
        <el-col :xs="24" :sm="16">
          <el-checkbox v-if="canEditContacts" v-model="onlyMissing" style="margin-right: 16px">
            보호자 번호 미등록 {{ missingContacts.length }}명
          </el-checkbox>
          <el-button @click="fetchStudents" :icon="Refresh" size="large">
            새로고침
          </el-button>
          <el-button
            v-if="authStore.isAdmin" link type="info" data-test="expired-students"
            @click="openPrivacyDialog()"
          >파기·파일 정리</el-button>
          <el-button
            v-if="authStore.isAdmin" link type="info" data-test="kakao-unlink-jobs"
            @click="kakaoUnlinkDialogVisible = true"
          >카카오 해제 대기</el-button>
        </el-col>
      </el-row>
    </el-card>

    <!-- Students Table -->
    <el-card shadow="never">
      <el-table
        :data="tableData"
        v-loading="loading"
        style="width: 100%"
        stripe
      >
        <el-table-column prop="id" label="ID" width="80" align="center">
          <template #default="{ row }">
            <el-tag type="info" size="small">{{ row.id }}</el-tag>
          </template>
        </el-table-column>

        <el-table-column prop="name" label="학생명" min-width="120">
          <template #default="{ row }">
            <div
              style="display: flex; align-items: center; gap: 8px; cursor: pointer"
              @click="navigateToDetail(row.id)"
            >
              <el-avatar size="small" :icon="UserFilled" />
              <span style="font-weight: 500; color: #409eff">{{ row.name }}</span>
            </div>
          </template>
        </el-table-column>
        
        <el-table-column prop="grade" label="학년" min-width="100">
          <template #default="{ row }">
            <el-tag type="info">{{ row.grade }}</el-tag>
          </template>
        </el-table-column>

        <el-table-column prop="school" label="학교" min-width="150">
          <template #default="{ row }">
            <div style="display: flex; align-items: center; gap: 8px">
              <el-icon color="#909399">
                <School />
              </el-icon>
              {{ row.school }}
            </div>
          </template>
        </el-table-column>

        <el-table-column v-if="canEditContacts" label="보호자 연락처" min-width="174">
          <template #default="{ row }">
            <el-button v-if="row.guardianContactVersion != null" link type="primary"
              data-test="edit-contacts" :aria-label="row.name + ' 보호자 연락처 수정'" @click="openContacts(row)">
              {{ row.parentPhone ? maskContact(row.parentPhone) : '+ 번호 등록' }}
              <el-tag v-if="row.guardianContacts?.length > 1" size="small" style="margin-left: 4px">+{{ row.guardianContacts.length - 1 }}</el-tag>
            </el-button>
            <span v-else class="class-count">—</span>
          </template>
        </el-table-column>

        <el-table-column v-else prop="academyName" label="학원" min-width="150">
          <template #default="{ row }">
            <div style="display: flex; align-items: center; gap: 8px">
              <el-icon color="#67c23a">
                <OfficeBuilding />
              </el-icon>
              {{ row.academyName }}
            </div>
          </template>
        </el-table-column>

        <el-table-column prop="className" label="소속 반" min-width="210">
          <template #default="{ row }">
            <div class="student-classes">
              <el-tag v-for="(className, index) in currentClassNames(row).slice(0, 2)" :key="index" type="success" size="small">
                {{ className }}
              </el-tag>
              <span v-if="currentClassNames(row).length > 2" class="class-count" :title="currentClassNames(row).join(', ')">
                +{{ currentClassNames(row).length - 2 }}
              </span>
              <span v-if="!currentClassNames(row).length" class="class-count">수강 중인 반 없음</span>
              <el-button link type="primary" size="small" @click="openEnrollmentDialog(row)">
                {{ authStore.isAssistant ? '소속 보기' : '반 관리' }}
              </el-button>
            </div>
          </template>
        </el-table-column>

        <el-table-column v-if="authStore.isAdmin || authStore.activeRole === 'TEACHER'" label="보호자" width="120">
          <template #default="{ row }">
            <el-button v-if="canInviteGuardian(row)" size="small" plain type="primary"
              data-test="guardian-invite" @click="inviteStudent = row">
              학부모 초대
            </el-button>
          </template>
        </el-table-column>

        <el-table-column label="작업" width="145" fixed="right">
          <template #default="{ row }">
            <el-button
              v-if="!authStore.isAssistant"
              size="small"
              type="primary"
              data-test="edit-student"
              circle
              @click="openEditDialog(row)"
            >
              <el-icon><Edit /></el-icon>
            </el-button>
            <el-button
              v-if="authStore.isAdmin"
              size="small"
              link
              type="info"
              data-test="student-privacy"
              @click="openPrivacyDialog(row)"
            >
              개인정보
            </el-button>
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

    <!-- Add/Edit Dialog -->
    <el-dialog 
      v-model="dialogVisible"
      :title="editMode ? '학생 정보 수정' : '새 학생 추가'"
      width="500px"
      :before-close="() => dialogVisible = false"
    >
      <el-form 
        :model="currentStudent" 
        label-width="80px"
        label-position="left"
      >
        <el-form-item label="학생명" required>
          <el-input 
            v-model="currentStudent.name" 
            placeholder="학생명을 입력하세요"
            :prefix-icon="User"
          />
        </el-form-item>
        
        <el-form-item label="학년" required>
          <el-input
            v-model="currentStudent.grade"
            placeholder="학년을 입력하세요 (예: 중1, 고2)"
          />
        </el-form-item>

        <el-form-item label="학교" required>
          <el-input
            v-model="currentStudent.school"
            placeholder="학교명을 입력하세요"
          />
        </el-form-item>

        <el-form-item label="학원" required>
          <el-select
            v-model="currentStudent.academyId"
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

        <el-form-item v-if="!editMode" label="반" required>
          <el-select
            v-model="currentStudent.classId"
            placeholder="반을 선택하세요"
            :disabled="!currentStudent.academyId"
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

        <el-form-item v-else label="소속 반">
          <span style="color: var(--el-text-color-secondary); font-size: 12px">반 배정은 학생 목록의 ‘반 관리’에서 변경할 수 있습니다.</span>
        </el-form-item>

        <template v-if="!editMode">
          <el-form-item label="보호자명" required>
            <el-input
              v-model="currentStudent.parentName"
              placeholder="보호자 이름을 입력하세요"
            />
          </el-form-item>

          <el-form-item label="보호자 전화" required>
            <el-input
              v-model="currentStudent.parentPhone"
              placeholder="010-1234-5678"
            />
          </el-form-item>

          <el-form-item label="학생 전화">
            <el-input
              v-model="currentStudent.contactPhone"
              placeholder="선택 입력"
            />
          </el-form-item>

          <el-alert type="info" :closable="false" style="margin-bottom: 18px">
            초기 PIN은 보호자 휴대폰 뒤 4자리입니다.
          </el-alert>
        </template>

        <el-form-item v-if="editMode" label="PIN (선택)">
          <el-input
            v-model="currentStudent.pin"
            placeholder="PIN을 변경하려면 입력하세요 (4자리)"
            maxlength="4"
            show-password
          />
          <div style="color: #909399; font-size: 12px; margin-top: 4px">
            비워두면 PIN이 변경되지 않습니다
          </div>
        </el-form-item>
      </el-form>
      
      <template #footer>
        <span>
          <el-button @click="dialogVisible = false">취소</el-button>
          <el-button
            type="primary"
            @click="handleSubmit"
            data-test="submit-student"
            :disabled="!canSubmitStudent"
          >
            {{ editMode ? '수정' : '추가' }}
          </el-button>
        </span>
      </template>
    </el-dialog>

    <el-dialog
      v-model="consentDialogVisible"
      :title="consentLink ? '보호자 동의 링크' : '학생 등록 완료'"
      width="560px"
      @closed="createdConsent = null"
    >
      <el-alert type="success" :closable="false" style="margin-bottom: 16px">
        {{ createdConsent?.name }} 학생이 등록되었습니다.
        {{ consentLink ? '아래 링크를 보호자에게 전달하세요. 학부모 동의 후 학생이 로그인할 수 있습니다.' : '학부모 동의 링크 없이 학생 ID와 초기 PIN으로 로그인할 수 있습니다.' }}
      </el-alert>
      <p style="color: #606266; font-size: 14px; line-height: 1.6;">
        첫 로그인 후 학생 본인 동의 화면이 안내되면 동의를 완료해야 서비스를 이용할 수 있습니다.
        학부모 동의와 학생 본인 동의는 별도 절차입니다.
      </p>
      <el-input v-if="consentLink" :model-value="consentLink" readonly>
        <template #append>
          <el-button @click="copyConsentLink">복사</el-button>
        </template>
      </el-input>
      <div v-else-if="createdConsent">
        <p>학생 ID: {{ createdConsent.id }}</p>
        <p>초기 PIN: {{ createdConsent.parentPhone?.replace(/\D/g, '').slice(-4) }}</p>
      </div>
      <template #footer>
        <el-button type="primary" @click="consentDialogVisible = false">확인</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<style scoped>
.el-card {
  border-radius: 8px;
}

.el-table {
  border-radius: 8px;
  overflow: hidden;
}

.student-actions { display: flex; gap: 8px; flex-wrap: wrap; }
.student-actions .el-button { margin-left: 0; }
.student-classes { display: flex; align-items: center; flex-wrap: wrap; gap: 6px; }
.class-count { font-size: 12px; color: var(--el-text-color-secondary); }
</style>
