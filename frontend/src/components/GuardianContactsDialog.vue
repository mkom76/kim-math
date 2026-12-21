<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { Download, Upload } from '@element-plus/icons-vue'
import { isAxiosError } from 'axios'
import { studentAPI, type GuardianContactChange, type GuardianConsentLink, type Student } from '@/api/client'
import { contactForm, contactWorkbook, headers, maxRows, previewContact, previewSheet, type Preview } from './guardianContacts'

const props = defineProps<{ student: Student | null; roster: Student[] }>()
const emit = defineEmits<{ close: []; saved: [links: GuardianConsentLink[]] }>()
const form = ref(contactForm(props.student ?? undefined))
const history = ref<GuardianContactChange[]>([])
const historyFailed = ref(false)
const input = ref<HTMLInputElement>()
const paste = ref('')
const source = ref('')
const batch = ref<Preview[]>([])
const error = ref('')
const busy = ref(false)
const single = computed(() => props.student && previewContact(props.student, form.value))
const rows = computed(() => single.value ? [single.value] : batch.value)
const updates = computed(() => rows.value.flatMap(row => row.update ? [row.update] : []))
const errors = computed(() => rows.value.filter(row => row.error))
const changingPhone = computed(() => updates.value.some(item =>
  item.parentPhone !== undefined || item.secondaryParentPhone !== undefined))
const canSave = computed(() => !busy.value && !errors.value.length && updates.value.length > 0)
const changesFirst = computed(() => [
  ...errors.value, ...batch.value.filter(row => row.update),
  ...batch.value.filter(row => !row.error && !row.update),
])

onMounted(async () => {
  if (!props.student?.id) return
  try {
    history.value = (await studentAPI.guardianContactHistory(props.student.id)).data
  } catch {
    historyFailed.value = true
  }
})

function previewPaste() {
  preview(paste.value.split(/\r?\n/).map(line => line.split('\t')), '붙여넣기')
}

function clearPreview() {
  error.value = ''
  batch.value = []
  source.value = ''
}

async function download() {
  busy.value = true
  try {
    const sheet = await contactWorkbook(props.roster)
    await sheet.toFile('보호자-연락처.xlsx')
  } catch {
    ElMessage.error('엑셀 양식을 만들지 못했습니다.')
  } finally {
    busy.value = false
  }
}

function preview(data: Parameters<typeof previewSheet>[0], label: string) {
  clearPreview()
  try {
    batch.value = previewSheet(data, props.roster)
    source.value = label
  } catch (e) {
    error.value = e instanceof Error ? e.message : '입력한 내용을 확인해 주세요.'
  }
}

async function loadFile() {
  const file = input.value?.files?.[0]
  if (!file || !input.value) return
  input.value.value = ''
  clearPreview()
  paste.value = ''
  if (!/\.xlsx$/i.test(file.name) || file.size > 2 * 1024 * 1024) {
    error.value = '2MB 이하의 .xlsx 파일을 선택해 주세요.'
    return
  }
  busy.value = true
  try {
    const { readSheet } = await import('read-excel-file/browser')
    const data = await readSheet(file, { worker: false })
    if (!headers.every((title, index) => data[0]?.[index] === title)) {
      error.value = '내려받은 양식의 첫 행과 열 순서를 유지해 주세요.'
      return
    }
    preview(data, file.name)
  } catch {
    error.value = '엑셀 파일을 읽지 못했습니다. 암호가 없는 .xlsx 파일을 사용해 주세요.'
  } finally {
    busy.value = false
  }
}

async function save() {
  if (!canSave.value) return
  busy.value = true
  error.value = ''
  try {
    const { data } = await studentAPI.updateGuardianContacts(updates.value)
    const extra = data.revokedInvitations ? ` 미사용 초대 ${data.revokedInvitations}건을 무효화했습니다.` : ''
    ElMessage.success(`보호자 연락처 ${data.updated}명 저장 완료.${extra}`)
    emit('saved', data.consentLinks ?? [])
  } catch (e) {
    error.value = (isAxiosError(e) && e.response?.data?.message) || '저장 결과를 확인할 수 없습니다. 목록을 새로고침해 주세요.'
  } finally {
    busy.value = false
  }
}
</script>

<template>
  <el-dialog :model-value="true" :title="student ? '보호자 연락처' : '보호자 연락처 일괄 수정'"
    :width="student ? 'min(510px, 94vw)' : 'min(850px, 94vw)'" top="6vh"
    :close-on-click-modal="false" :show-close="!busy" :close-on-press-escape="!busy"
    @close="!busy && emit('close')">
    <div class="contact-dialog">
      <template v-if="student">
        <div class="identity">
          <strong>{{ student.name }}</strong> · ID {{ student.id }} · {{ student.school }} {{ student.grade }}
        </div>
        <el-form label-position="top" :disabled="busy" @submit.prevent>
          <div class="pair">
            <el-form-item label="대표 보호자명">
              <el-input v-model="form.parentName" maxlength="50" placeholder="이름 또는 관계" />
            </el-form-item>
            <el-form-item label="대표 전화번호" required>
              <el-input v-model="form.parentPhone" type="tel" maxlength="20" placeholder="010-0000-0000" />
            </el-form-item>
          </div>
          <div class="pair">
            <el-form-item label="추가 보호자명">
              <el-input v-model="form.secondaryParentName" maxlength="50" placeholder="선택 입력" />
            </el-form-item>
            <el-form-item label="추가 전화번호">
              <el-input v-model="form.secondaryParentPhone" type="tel" maxlength="20" placeholder="선택 입력" />
            </el-form-item>
          </div>
        </el-form>
        <div v-if="single?.error" class="error" role="alert">{{ single.error }}</div>
        <div v-if="student.secondaryParentPhone && !form.secondaryParentPhone && !form.secondaryParentName" class="error">
          저장하면 추가 보호자 연락처가 삭제됩니다.
        </div>
        <details v-if="history.length || historyFailed">
          <summary>최근 변경 이력</summary>
          <div v-if="historyFailed">이력을 불러오지 못했습니다.</div>
          <div v-for="(entry, i) in history" :key="i" class="history">
            {{ entry.changedAt.slice(0, 16).replace('T', ' ') }} · 교사 #{{ entry.teacherId }} · {{ entry.changedFields }}
          </div>
        </details>
      </template>

      <template v-else>
        <div>
          <strong>현재 검색 결과 중 수정 가능한 학생 {{ roster.length }}명</strong>
          <p>양식에는 학생 ID, 학생명, 버전만 채워집니다. 바꿀 항목만 입력하세요. 빈칸은 기존 값을 유지하며 입력하지 않은 행은 건너뜁니다.</p>
        </div>
        <div class="tools">
          <el-button :icon="Download" :disabled="busy || !roster.length" @click="download">엑셀 양식 받기</el-button>
          <el-button :icon="Upload" :disabled="busy" type="primary" plain @click="input?.click()">엑셀 파일 선택</el-button>
          <input ref="input" hidden type="file" accept=".xlsx" @change="loadFile" />
          <small>.xlsx · 첫 시트 · 최대 2MB / {{ maxRows }}명</small>
        </div>
        <details>
          <summary>엑셀에서 직접 붙여넣기</summary>
          <p>학생 ID → 학생명 → 대표 보호자명 → 대표 전화번호 → 추가 보호자명 → 추가 전화번호</p>
          <el-input v-model="paste" type="textarea" :rows="3" :disabled="busy" resize="vertical"
            placeholder="엑셀에서 셀을 복사하여 붙여넣으세요." @input="clearPreview" />
          <el-button :disabled="busy || !paste.trim()" @click="previewPaste">
            미리보기
          </el-button>
        </details>
        <template v-if="source">
          <div class="summary" aria-live="polite">
            <strong>{{ source }}</strong>
            <span>변경 {{ updates.length }}명</span>
            <span>변경 없음 {{ batch.length - updates.length - errors.length }}명</span>
            <span :class="{ error: errors.length }">오류 {{ errors.length }}명</span>
          </div>
          <div class="grid">
            <table>
              <thead><tr><th>행</th><th>학생 ID</th><th>학생명</th><th>변경 전 → 변경 후</th></tr></thead>
              <tbody>
                <tr v-for="r in changesFirst" :key="r.row">
                  <td>{{ r.row }}</td><td>{{ r.id }}</td><td>{{ r.name }}</td>
                  <td>
                    <span v-if="r.error" class="error">{{ r.error }}</span>
                    <span v-else-if="!r.update">변경 없음</span>
                    <div v-for="c in r.error ? [] : r.changes" :key="c.label">
                      {{ c.label }} · {{ c.before || '미등록' }} → <strong>{{ c.after }}</strong>
                    </div>
                  </td>
                </tr>
              </tbody>
            </table>
          </div>
          <div v-if="errors.length" class="error">오류 행을 수정한 뒤 다시 불러오세요. 전체가 유효할 때만 저장합니다.</div>
        </template>
      </template>
      <div class="notice">
        <strong>학생 PIN은 유지됩니다.</strong> 대표·추가 번호 모두 보호자 가입 확인에 사용합니다.
        <div v-if="changingPhone">번호 변경 시 미사용 초대 링크는 만료됩니다. 이미 연결된 보호자 계정은 유지됩니다.</div>
        <div v-if="updates.some(u => u.parentName !== undefined || u.parentPhone !== undefined)">대표 연락처를 바꾸면 기존 동의 링크가 만료되며, 동의 대기 중이면 저장 후 새 링크가 표시됩니다.</div>
      </div>
      <div v-if="error" class="error" role="alert">{{ error }}</div>
    </div>
    <template #footer>
      <el-button :disabled="busy" @click="emit('close')">취소</el-button>
      <el-button type="primary" :disabled="!canSave" :loading="busy" data-test="save-contacts" @click="save">
        {{ student ? '연락처 저장' : updates.length + '명 일괄 저장' }}
      </el-button>
    </template>
  </el-dialog>
</template>

<style scoped>
.contact-dialog { display: grid; grid-template-columns: minmax(0, 1fr); gap: 16px; line-height: 1.6; word-break: keep-all; overflow-wrap: anywhere; }
.identity { padding-bottom: 12px; border-bottom: 1px solid var(--el-border-color-lighter); }
.identity strong { font-size: 17px; color: var(--el-text-color-primary); }
.pair { display: grid; grid-template-columns: 2fr 3fr; gap: 14px; }
.pair:last-child :deep(.el-form-item) { margin-bottom: 0; }
.tools, .summary { display: flex; flex-wrap: wrap; align-items: center; gap: 10px; }
.tools .el-button { margin: 0; }
.summary strong { margin-right: auto; }
p, .history { margin: 5px 0 0; }
summary { cursor: pointer; font-weight: 500; color: var(--el-color-primary); }
details .el-button, details .el-textarea { margin-top: 8px; }
.notice { border-radius: 8px; background: var(--el-color-primary-light-9); padding: 12px; font-size: 13px; }
.error { color: var(--el-color-danger-dark-2); }
.grid { max-height: 33vh; overflow: auto; border: 1px solid var(--el-border-color-lighter); border-radius: 8px; }
table { width: 100%; border-collapse: collapse; font-size: 13px; }
th, td { padding: 8px 12px; text-align: left; border-bottom: 1px solid var(--el-border-color-lighter); }
th { position: sticky; top: 0; background: var(--el-fill-color-light); white-space: nowrap; }
td strong { color: var(--el-color-primary-dark-2); }
@media (max-width: 440px) { .pair { grid-template-columns: minmax(0, 1fr); gap: 0; } .pair:last-child :deep(.el-form-item) { margin-bottom: 10px; } }
</style>
