<script setup lang="ts">
import { ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { authAPI } from '@/api/client'

const router = useRouter()
const loading = ref(false)

const start = async () => {
  const invitation = window.location.hash.slice(1)
  if (!invitation) {
    ElMessage.error('유효하지 않은 초대 링크입니다.')
    return
  }
  loading.value = true
  try {
    await authAPI.acceptGuardianInvitation(invitation)
    history.replaceState(null, '', window.location.pathname)
    window.location.assign(authAPI.kakaoLoginUrl('guardian'))
  } catch {
    loading.value = false
    ElMessage.error('보호자 초대를 확인하지 못했습니다.')
  }
}
</script>

<template>
  <main class="center-page">
    <el-card class="join-card" shadow="never">
      <h1>보호자 초대</h1>
      <p>선생님이 보낸 초대 링크입니다. 카카오 인증 후 등록된 보호자 연락처로 한 번 더 확인합니다.</p>
      <el-alert title="연결 후 학생의 학습 정보는 읽기 전용으로 제공됩니다." type="info" :closable="false" show-icon />
      <el-button class="kakao-button" size="large" :loading="loading" @click="start">카카오로 보호자 가입</el-button>
      <el-button text @click="router.replace('/login')">로그인으로 돌아가기</el-button>
    </el-card>
  </main>
</template>

<style scoped>
.center-page { min-height: 100vh; display: grid; place-items: center; padding: 20px; background: #f5f7fa; }
.join-card { width: min(100%, 520px); border-radius: 16px; text-align: center; }
h1 { margin: 4px 0 12px; }
p { margin: 0 0 20px; color: #606266; line-height: 1.65; }
.kakao-button { width: 100%; margin: 24px 0 10px; border-color: #fee500; background: #fee500; color: #191919; font-weight: 700; }
</style>
