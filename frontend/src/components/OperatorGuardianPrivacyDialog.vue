<script setup lang="ts">
import { computed, onBeforeUnmount, ref, watch } from 'vue'
import { operatorGuardianPrivacyAPI, type GuardianAccountStatus } from '@/api/client'
import GuardianPrivacyDialog from './GuardianPrivacyDialog.vue'
import KakaoUnlinkDialog from './KakaoUnlinkDialog.vue'

const props = defineProps<{ visible: boolean }>()
const emit = defineEmits<{ 'update:visible': [visible: boolean] }>()
const accounts = ref<GuardianAccountStatus[]>([])
const loading = ref(false)
const error = ref('')
const selected = ref<GuardianAccountStatus | null>(null)
const showPurge = ref(false)
const showUnlinks = ref(false)
let revision = 0
const childOpen = computed(() => showPurge.value || showUnlinks.value)
const visible = computed({ get: () => props.visible, set: value => { if (!loading.value && !childOpen.value) emit('update:visible', value) } })
async function load() {
  if (loading.value || !props.visible) return
  const current = ++revision
  loading.value = true
  accounts.value = []
  error.value = ''
  try {
    const { data } = await operatorGuardianPrivacyAPI.getExpired()
    if (current === revision && props.visible) accounts.value = data
  } catch {
    if (current === revision) error.value = '보유기간 만료 대상을 불러오지 못했습니다. 운영자 권한을 확인해 주세요.'
  } finally { if (current === revision) loading.value = false }
}
watch(() => props.visible, value => {
  revision++
  loading.value = false
  accounts.value = []
  selected.value = null
  showPurge.value = false
  showUnlinks.value = false
  if (value) void load()
}, { immediate: true })
onBeforeUnmount(() => { revision++ })
const date = (value: string | null) => value ? new Date(value).toLocaleDateString('ko-KR') : '기록 없음'
</script>

<template>
  <el-dialog v-model="visible" title="서비스 운영자 · 보호자 개인정보 관리" width="min(660px, 94vw)"
    :show-close="!loading && !childOpen" :close-on-click-modal="!loading && !childOpen" :close-on-press-escape="!loading && !childOpen">
    <p>현재 학원과 무관한 서비스 전체 보호자 계정을 관리합니다. 지정된 운영자만 접근할 수 있습니다.</p>
    <p>활성 학생 연결이 없고 마지막 이용·연결 해제 후 3년이 지난 계정을 최대 100개 표시합니다. 자동 삭제하지 않습니다.</p>
    <el-alert v-if="error" type="error" :closable="false" data-test="operator-privacy-error">{{ error }}</el-alert>
    <div v-loading="loading">
      <p v-if="!loading && !error && !accounts.length">보유기간이 만료된 보호자가 없습니다.</p>
      <section v-for="account in accounts" :key="account.lifecycleId" class="account-row">
        <div><strong>계정 #{{ account.accountId }} · 보호자 등록 #{{ account.lifecycleId }}</strong><p>파기 기준일 {{ date(account.purgeAfter) }}</p></div>
        <el-button :disabled="loading || childOpen" :data-test="`operator-review-${account.accountId}`" @click="selected = account; showPurge = true">삭제 영향 확인</el-button>
      </section>
    </div>
    <template #footer>
      <el-button :disabled="loading || childOpen" data-test="operator-unlinks" @click="showUnlinks = true">카카오 해제 대기</el-button>
      <el-button :disabled="loading || childOpen" data-test="operator-refresh" @click="load">새로고침</el-button>
      <el-button :disabled="loading || childOpen" @click="visible = false">닫기</el-button>
    </template>
  </el-dialog>
  <GuardianPrivacyDialog v-model:visible="showPurge" :account="selected" operator @completed="load" />
  <KakaoUnlinkDialog v-model:visible="showUnlinks" operator />
</template>

<style scoped>
p { color: var(--el-text-color-secondary); font-size: 13px; line-height: 1.7; }
.account-row { display: flex; justify-content: space-between; align-items: center; gap: 12px; padding: 14px 0; border-bottom: 1px solid var(--el-border-color-light); }
</style>
