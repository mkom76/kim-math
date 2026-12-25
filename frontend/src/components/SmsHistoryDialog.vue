<script setup lang="ts">
import { onBeforeUnmount, ref, watch } from 'vue'
import { useAuthStore } from '@/stores/auth'
import { smsAPI, smsError, smsStatusLabel, type SmsBatch, type SmsBatchSummary } from '@/api/sms'

const props = defineProps<{ visible: boolean }>()
const emit = defineEmits<{ (e: 'update:visible', value: boolean): void; (e: 'resume', value: SmsBatch): void }>()
const auth = useAuthStore()
const batches = ref<SmsBatchSummary[]>([])
const selected = ref<SmsBatch | null>(null)
const busy = ref(false)
const error = ref('')
let generation = 0

async function load() {
  const run = ++generation
  batches.value = []
  selected.value = null
  busy.value = true
  error.value = ''
  try {
    const response = await smsAPI.getBatches()
    if (run === generation) batches.value = response.data
  } catch (cause) {
    if (run === generation) error.value = smsError(cause, '발송 내역을 불러오지 못했습니다.')
  } finally {
    if (run === generation) busy.value = false
  }
}

async function showDetail(row: SmsBatchSummary | null) {
  if (!row || busy.value) return
  const run = ++generation
  selected.value = null
  error.value = ''
  busy.value = true
  try {
    const response = await smsAPI.getBatch(row.id)
    if (run === generation) selected.value = response.data
  } catch (cause) {
    if (run === generation) error.value = smsError(cause, '문자 상세 내역을 불러오지 못했습니다.')
  } finally {
    if (run === generation) busy.value = false
  }
}

async function refresh() {
  if (!selected.value || busy.value) return
  const run = generation
  const id = selected.value.id
  busy.value = true
  error.value = ''
  try {
    const response = selected.value.providerMessageId && !selected.value.testMode ? await smsAPI.refresh(id) : await smsAPI.getBatch(id)
    if (run !== generation) return
    selected.value = response.data
    batches.value = batches.value.map(item => item.id === id ? { ...item, status: response.data.status, recipientCount: response.data.recipients.length } : item)
  } catch (cause) {
    if (run === generation) error.value = smsError(cause, '결과를 확인하지 못했습니다. 내역을 유지하고 다시 확인해 주세요.')
  } finally {
    if (run === generation) busy.value = false
  }
}

watch(() => props.visible, visible => { if (visible) void load() }, { immediate: true })
watch(() => [auth.userId, auth.activeAcademyId, auth.activeRole], () => {
  generation++
  batches.value = []
  selected.value = null
  error.value = ''
  busy.value = false
  emit('update:visible', false)
})
onBeforeUnmount(() => { generation++ })
</script>

<template>
  <el-dialog :model-value="visible" title="내 문자 발송 내역" width="min(900px, 96vw)" @update:model-value="emit('update:visible', $event)">
    <div v-loading="busy">
      <p v-if="auth.isAssistant">현재 배정된 반에서 내가 작성한 최근 50건입니다. 발송 접수와 수신 완료는 구분됩니다.</p>
      <p v-else>현재 학원에서 내 솔라피 계정을 사용한 최근 50건입니다. 담당 반의 조교가 작성한 문자도 포함됩니다.</p>
      <el-alert v-if="error" :title="error" type="error" :closable="false" show-icon />
      <el-button :disabled="busy" @click="load">내역 새로고침</el-button>
      <el-table :data="batches" :max-height="300" stripe highlight-current-row @row-click="showDetail">
        <el-table-column label="작성 시각" min-width="160"><template #default="{ row }">{{ new Date(row.createdAt).toLocaleString('ko-KR') }}</template></el-table-column>
        <el-table-column label="작성자 · 발송 계정" min-width="175">
          <template #default="{ row }">
            <template v-if="row.assistantClassId">
              {{ row.className || '삭제된 반' }} · {{ row.actorName }} 조교<br />{{ row.ownerName }} 선생님 계정
            </template>
            <template v-else>본인</template>
          </template>
        </el-table-column>
        <el-table-column label="건수" width="145"><template #default="{ row }">{{ row.purpose === 'DIRECT' ? '직접 · ' : '' }}{{ row.messageType }} {{ row.recipientCount }}건</template></el-table-column>
        <el-table-column label="상태" min-width="160"><template #default="{ row }">{{ smsStatusLabel[row.status as SmsBatch['status']] }}{{ row.testMode ? ' (테스트)' : '' }}</template></el-table-column>
        <el-table-column label="상세" width="82">
          <template #default="{ row }">
            <el-button link type="primary" :disabled="busy" @click.stop="showDetail(row)">보기</el-button>
          </template>
        </el-table-column>
      </el-table>
      <template v-if="selected">
        <div class="sms-history-actions">
          <strong>내역 #{{ selected.id }} · {{ smsStatusLabel[selected.status] }}</strong>
          <el-button :disabled="busy" @click="refresh">{{ selected.providerMessageId && !selected.testMode ? '수신 결과 조회' : '접수 상태 확인' }}</el-button>
          <el-button v-if="selected.status === 'DRAFT' && !selected.testMode && !auth.isAssistant && !selected.assistantClassId && (selected.purpose === 'GENERAL' || selected.purpose === 'DIRECT')" type="primary" :disabled="busy" @click="emit('resume', selected)">미리보기 이어서 확인</el-button>
        </div>
        <el-alert v-if="selected.status === 'UNKNOWN' || selected.status === 'SENDING'" title="접수 여부 확인이 필요합니다. 중복 문자를 막기 위해 재발송 전에 솔라피 발송 내역도 확인해 주세요." type="warning" :closable="false" />
        <el-alert v-if="selected.note" :title="selected.note" type="info" :closable="false" />
        <el-table :data="selected.recipients" :max-height="280" stripe>
          <el-table-column v-if="selected.purpose === 'GENERAL'" prop="studentName" label="학생" width="110" />
          <el-table-column prop="phone" :label="selected.purpose === 'DIRECT' ? '직접 입력 번호' : '대표 보호자 번호'" width="150" />
          <el-table-column label="내용" min-width="260"><template #default="{ row }"><div class="sms-history-text">{{ row.text }}</div></template></el-table-column>
          <el-table-column prop="deliveryState" label="수신 상태" width="130" />
        </el-table>
        <p v-for="(item, index) in selected.skipped" :key="`${item.studentId}-${index}`">제외 · {{ item.studentName }}: {{ item.reason }}</p>
      </template>
    </div>
    <template #footer><el-button @click="emit('update:visible', false)">닫기</el-button></template>
  </el-dialog>
</template>

<style scoped>
.sms-history-actions { display: flex; align-items: center; gap: 12px; flex-wrap: wrap; margin: 20px 0 12px; }
.sms-history-text { white-space: pre-wrap; overflow-wrap: anywhere; font-size: 13px; }
.el-alert { margin: 12px 0; }
</style>
