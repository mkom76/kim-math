<script setup lang="ts">
import { computed, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { guardianAPI, type Student } from '@/api/client'

const props = defineProps<{ student: Student }>()
defineEmits<{ close: []; register: [student: Student] }>()

const loading = ref(false)
const invitation = ref<{ invitationUrl: string; expiresAt: string } | null>(null)
const hasPhone = computed(() => [props.student.parentPhone, ...(props.student.guardianContacts ?? []).map(c => c.phone)]
  .some(phone => phone && phone.replace(/\D/g, '').length >= 4))
const message = computed(() => [
  '안녕하세요. 김수학입니다.',
  '자녀의 수업 피드백과 학습 기록을 확인하실 수 있도록 보호자 계정을 연결해 주세요.',
  '아래 일회용 링크에서 카카오로 로그인한 뒤 학원에 등록된 보호자 휴대폰 번호 뒤 4자리를 입력해 주세요.',
  invitation.value?.invitationUrl,
].join('\n'))

async function create() {
  if (!props.student.id || !hasPhone.value || loading.value || invitation.value) return
  loading.value = true
  try {
    invitation.value = (await guardianAPI.createInvitation(props.student.id)).data
  } catch {
    ElMessage.error('초대 링크를 만들지 못했습니다. 담당 반과 학생 정보를 확인해 주세요.')
  } finally {
    loading.value = false
  }
}

async function copy() {
  try {
    await navigator.clipboard.writeText(message.value)
    ElMessage.success('안내 문구와 링크를 복사했습니다. 보호자에게 직접 전달해 주세요.')
  } catch {
    ElMessage.error('자동 복사가 되지 않습니다. 안내 문구를 직접 선택해 복사해 주세요.')
  }
}
</script>

<template>
  <el-dialog
    :model-value="true"
    title="학부모 초대"
    width="min(460px, 92vw)"
    :close-on-click-modal="false"
    :show-close="!loading"
    :close-on-press-escape="!loading"
    @close="$emit('close')"
  >
    <strong>{{ student.name }} (학생 ID {{ student.id }})</strong>
    <p v-if="!hasPhone">보호자 휴대폰 번호를 먼저 등록한 뒤 초대 링크를 만들어 주세요.</p>
    <template v-else-if="invitation">
      <p>보호자 한 분에게만 전달해 주세요. 여러 분을 초대하려면 링크를 각각 발급해 주세요.</p>
      <el-input type="textarea" :rows="8" readonly :model-value="message" aria-label="보호자 초대 안내 문구" />
      <p>{{ new Date(invitation.expiresAt).toLocaleString('ko-KR') }}까지 유효합니다.</p>
    </template>
    <p v-else>보호자가 수업 피드백과 학습 기록을 읽을 수 있는 일회용 초대 링크를 만듭니다. 자동으로 발송되지는 않습니다.</p>
    <p v-if="(student.guardianContacts?.length ?? 0) > 1">등록된 보호자는 각자 본인 번호 뒤 4자리로 가입할 수 있습니다.</p>
    <template #footer>
      <el-button :disabled="loading" @click="$emit('close')">닫기</el-button>
      <el-button v-if="invitation" type="primary" data-test="copy-invite" @click="copy">안내 문구와 링크 복사</el-button>
      <el-button v-else-if="hasPhone" type="primary" data-test="issue-invite" :loading="loading" @click="create">초대 링크 만들기</el-button>
      <el-button v-else-if="student.guardianContactVersion != null" type="primary" data-test="register-contact"
        @click="$emit('register', student)">연락처 등록</el-button>
    </template>
  </el-dialog>
</template>

<style scoped>
p { margin: 12px 0; line-height: 1.6; word-break: keep-all; }
</style>
