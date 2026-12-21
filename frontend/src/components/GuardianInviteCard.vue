<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { guardianAPI } from '@/api/client'

const activeCount = ref<number | null>(null)

onMounted(async () => {
  try {
    activeCount.value = (await guardianAPI.getLinkStatus()).data.activeCount
  } catch {
    ElMessage.error('보호자 연결 상태를 확인하지 못했습니다.')
  }
})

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
    <p>보호자 초대 링크는 담당 선생님께 요청해 주세요.</p>
    <p v-if="activeCount !== null">현재 연결된 보호자 계정 {{ activeCount }}개</p>
    <el-button v-if="activeCount" type="danger" plain style="margin-top: 14px" @click="revoke">보호자 연결 해제</el-button>
  </el-card>
</template>

<style scoped>
.guardian-invite-card { margin-bottom: 24px; border-radius: 12px; }.guardian-invite-card p { margin: 0 0 16px; color: #606266; line-height: 1.55; }
</style>
