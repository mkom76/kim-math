<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { guardianAPI } from '@/api/client'

const loading = ref(false)
const invitationUrl = ref('')
const expiresAt = ref('')
const activeCount = ref(0)

onMounted(async () => {
  try { activeCount.value = (await guardianAPI.getLinkStatus()).data.activeCount } catch { /* card remains usable */ }
})

const create = async () => {
  loading.value = true
  try {
    const { data } = await guardianAPI.createInvitation()
    invitationUrl.value = data.invitationUrl
    expiresAt.value = data.expiresAt
  } catch { ElMessage.error('보호자 초대를 만들지 못했습니다.') }
  finally { loading.value = false }
}

const copy = async () => {
  await navigator.clipboard.writeText(invitationUrl.value)
  ElMessage.success('초대 링크를 복사했습니다.')
}

const revoke = async () => {
  await ElMessageBox.confirm('연결된 모든 보호자의 열람 권한을 해제할까요?', '보호자 연결 해제', { type: 'warning' })
  await guardianAPI.revokeStudentLinks()
  activeCount.value = 0
  ElMessage.success('보호자 연결을 해제했습니다.')
}
</script>

<template>
  <el-card shadow="never" class="guardian-invite-card">
    <template #header><strong>보호자 계정 연결</strong></template>
    <p>보호자가 내 학습 정보를 읽기 전용으로 확인할 수 있는 일회용 링크를 만듭니다.</p>
    <el-alert v-if="activeCount > 0" :title="`현재 연결된 보호자 계정 ${activeCount}개`" type="success" :closable="false" style="margin-bottom: 14px" />
    <el-button v-if="!invitationUrl" type="primary" :loading="loading" @click="create">보호자 초대 링크 만들기</el-button>
    <template v-else>
      <el-input :model-value="invitationUrl" readonly><template #append><el-button @click="copy">복사</el-button></template></el-input>
      <small>{{ new Date(expiresAt).toLocaleString() }}까지 유효하며 한 번만 사용할 수 있습니다.</small>
    </template>
    <el-button v-if="activeCount > 0" type="danger" plain style="margin-top: 14px" @click="revoke">보호자 연결 해제</el-button>
  </el-card>
</template>

<style scoped>
.guardian-invite-card { margin-bottom: 24px; border-radius: 12px; }.guardian-invite-card p { margin: 0 0 16px; color: #606266; line-height: 1.55; }.guardian-invite-card small { display: block; margin-top: 8px; color: #909399; }
</style>
