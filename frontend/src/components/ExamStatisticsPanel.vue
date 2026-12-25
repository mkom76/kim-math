<script setup lang="ts">
import { computed, reactive, ref, useId, watch } from 'vue'
import type { Submission } from '@/api/client'
import ErrorCauseTrends from './ErrorCauseTrends.vue'
import ExamScoreTrend from './ExamScoreTrend.vue'

const props = defineProps<{ submissions: Submission[] }>()
const emit = defineEmits<{ scoreSelection: [records: Submission[]] }>()
type Tab = 'causes' | 'scores'
const uid = useId()
const tabs: { key: Tab; label: string }[] = [
  { key: 'scores', label: '점수 변화' },
  { key: 'causes', label: '오답 원인별 변화' },
]
const active = ref<Tab>('scores')
const state = reactive<Record<Tab, { mode: 'all' | 'custom'; selected: string[]; open: boolean }>>({
  causes: { mode: 'all', selected: [], open: false },
  scores: { mode: 'all', selected: [], open: false },
})
const keyOf = (record: Submission) =>
  `${record.classId ?? ''}:${record.id ?? record.testId ?? record.test?.id ?? record.testTitle}`
const keys = computed(() => props.submissions.map(keyOf))
const pickerOpen = ref(false)
const draft = ref<string[]>([])
watch(
  () => keys.value.join('|'),
  () => {
    for (const tab of tabs) {
      state[tab.key].mode = 'all'
      state[tab.key].selected = []
      state[tab.key].open = false
    }
    pickerOpen.value = false
  },
  { immediate: true },
)
function recordsFor(tab: Tab) {
  const value = state[tab]
  return value.mode === 'all'
    ? props.submissions
    : props.submissions.filter((record) => value.selected.includes(keyOf(record)))
}
const causeRecords = computed(() => recordsFor('causes'))
const scoreRecords = computed(() => recordsFor('scores'))
const currentRecords = computed(() =>
  active.value === 'causes' ? causeRecords.value : scoreRecords.value,
)
watch(scoreRecords, (records) => emit('scoreSelection', records), { immediate: true })
function switchTab(tab: Tab) {
  active.value = tab
  pickerOpen.value = false
}
function openPicker() {
  draft.value =
    state[active.value].mode === 'all' ? [...keys.value] : [...state[active.value].selected]
  pickerOpen.value = true
}
function togglePicker() {
  if (pickerOpen.value) pickerOpen.value = false
  else openPicker()
}
function selectAll() {
  state[active.value].mode = 'all'
  pickerOpen.value = false
}
function applySelection() {
  if (!draft.value.length) return
  state[active.value].selected = [...draft.value]
  state[active.value].mode = draft.value.length === keys.value.length ? 'all' : 'custom'
  pickerOpen.value = false
}
function onTabKey(event: KeyboardEvent, index: number) {
  let next = index
  if (event.key === 'ArrowRight') next = (index + 1) % tabs.length
  else if (event.key === 'ArrowLeft') next = (index + tabs.length - 1) % tabs.length
  else if (event.key === 'Home') next = 0
  else if (event.key === 'End') next = tabs.length - 1
  else return
  event.preventDefault()
  switchTab(tabs[next]!.key)
  const list = (event.currentTarget as HTMLElement).parentElement
  list?.querySelectorAll<HTMLButtonElement>('[role="tab"]')[next]?.focus()
}
function dateLabel(record: Submission) {
  return (
    (record.submittedAt || record.lessonDate || record.createdAt || '').slice(0, 10) ||
    '날짜 미등록'
  )
}
</script>

<template>
  <section class="exam-report" aria-label="시험 변화 통계">
    <div class="exam-report__tabs" role="tablist" aria-label="시험 통계 영역">
      <button
        v-for="(tab, index) in tabs"
        :id="`${uid}-${tab.key}-tab`"
        :key="tab.key"
        type="button"
        role="tab"
        :aria-selected="active === tab.key"
        :aria-controls="`${uid}-${tab.key}-panel`"
        :tabindex="active === tab.key ? 0 : -1"
        @click="switchTab(tab.key)"
        @keydown="onTabKey($event, index)"
      >
        {{ tab.label }}
      </button>
    </div>
    <div v-if="submissions.length" class="exam-report__filters">
      <div class="exam-report__scope" role="group" aria-label="표시할 시험 범위">
        <button type="button" :aria-pressed="state[active].mode === 'all'" @click="selectAll">
          전체
        </button>
        <button type="button" :aria-pressed="state[active].mode === 'custom'" @click="openPicker">
          일부 선택
        </button>
      </div>
      <span class="exam-report__count" aria-live="polite"
        >{{ state[active].mode === 'all' ? '전체' : '선택한' }} {{ currentRecords.length }}개
        시험</span
      >
      <button
        type="button"
        class="exam-report__change"
        :aria-expanded="pickerOpen"
        :aria-controls="`${uid}-picker`"
        @click="togglePicker"
      >
        시험 선택
      </button>
    </div>
    <section
      v-if="pickerOpen"
      :id="`${uid}-picker`"
      class="exam-report__picker"
      aria-label="비교할 시험 선택"
    >
      <div class="exam-report__picker-tools">
        <strong>비교할 시험 선택</strong
        ><button type="button" @click="draft = [...keys]">전체 선택</button
        ><button type="button" @click="draft = []">선택 해제</button>
      </div>
      <div class="exam-report__choices">
        <label v-for="record in submissions" :key="keyOf(record)"
          ><input v-model="draft" type="checkbox" :value="keyOf(record)" /><span
            >{{ record.testTitle || record.test?.title || '시험'
            }}<small>{{ dateLabel(record) }}</small></span
          ></label
        >
      </div>
      <div class="exam-report__actions">
        <button type="button" @click="pickerOpen = false">취소</button
        ><button
          type="button"
          class="exam-report__apply"
          :disabled="!draft.length"
          @click="applySelection"
        >
          {{ draft.length }}개 시험 적용
        </button>
      </div>
    </section>
    <div
      v-show="active === 'causes'"
      :id="`${uid}-causes-panel`"
      role="tabpanel"
      :aria-labelledby="`${uid}-causes-tab`"
    >
      <ErrorCauseTrends :key="keys.join('|')" :submissions="causeRecords" collapse-details />
    </div>
    <div
      v-show="active === 'scores'"
      :id="`${uid}-scores-panel`"
      role="tabpanel"
      :aria-labelledby="`${uid}-scores-tab`"
    >
      <slot name="score-chart" :records="scoreRecords"
        ><ExamScoreTrend :submissions="scoreRecords"
      /></slot>
      <details
        v-if="scoreRecords.length"
        class="exam-report__details"
        :open="state.scores.open"
        @toggle="state.scores.open = ($event.target as HTMLDetailsElement).open"
      >
        <summary>
          상세 기록 보기 <span>{{ scoreRecords.length }}개 시험</span>
        </summary>
        <div v-if="state.scores.open"><slot name="score-records" :records="scoreRecords" /></div>
      </details>
    </div>
  </section>
</template>

<style scoped>
.exam-report {
  min-width: 0;
  margin-top: 20px;
  color: var(--student-ink);
}
.exam-report__tabs {
  display: flex;
  gap: 8px;
  border-bottom: 1px solid var(--student-border);
  margin-bottom: 18px;
}
.exam-report button {
  min-height: 44px;
  font: inherit;
  cursor: pointer;
}
.exam-report__tabs button {
  flex: 1;
  padding: 12px 8px;
  border: 0;
  border-bottom: 3px solid transparent;
  background: transparent;
  color: var(--student-muted);
  font-size: 15px;
  font-weight: 600;
}
.exam-report__tabs button[aria-selected='true'] {
  color: var(--student-primary);
  border-bottom-color: var(--student-primary);
}
.exam-report__filters {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 10px;
  margin-bottom: 16px;
}
.exam-report__scope {
  display: flex;
  gap: 4px;
  background: var(--student-background);
  padding: 4px;
  border-radius: 10px;
}
.exam-report__scope button {
  padding: 6px 14px;
  border: 0;
  border-radius: 8px;
  background: transparent;
  color: var(--student-muted);
  font-size: 13px;
}
.exam-report__scope button[aria-pressed='true'] {
  background: var(--student-surface);
  color: var(--student-primary);
  font-weight: 700;
}
.exam-report__count {
  color: var(--student-muted);
  font-size: 13px;
}
.exam-report__change {
  margin-left: auto;
}
.exam-report__change,
.exam-report__picker button {
  padding: 8px 12px;
  border: 1px solid var(--student-border);
  border-radius: 9px;
  background: var(--student-surface);
  color: var(--student-primary);
  font-size: 13px;
}
.exam-report__picker {
  padding: 16px;
  border: 1px solid var(--student-border);
  border-radius: 12px;
  background: var(--student-background);
  margin-bottom: 18px;
}
.exam-report__picker-tools {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
}
.exam-report__picker-tools strong {
  flex: 1;
  font-size: 14px;
}
.exam-report__picker-tools button {
  background: transparent;
  border: 0;
  padding: 6px;
}
.exam-report__choices {
  display: grid;
  max-height: 320px;
  overflow-y: auto;
  margin: 8px 0;
}
.exam-report__choices label {
  display: flex;
  align-items: center;
  gap: 12px;
  min-height: 52px;
  padding: 10px 2px;
  border-bottom: 1px solid var(--student-border);
  cursor: pointer;
}
.exam-report__choices input {
  width: 18px;
  height: 18px;
  flex-shrink: 0;
  accent-color: var(--student-primary);
}
.exam-report__choices span {
  min-width: 0;
  overflow-wrap: anywhere;
  font-size: 14px;
}
.exam-report__choices small {
  display: block;
  font-size: 12px;
  color: var(--student-muted);
}
.exam-report__actions {
  display: flex;
  justify-content: flex-end;
  gap: 8px;
  margin-top: 12px;
}
.exam-report__actions .exam-report__apply {
  background: var(--student-primary);
  color: var(--student-surface);
  border-color: var(--student-primary);
}
.exam-report__apply:disabled {
  opacity: 0.5;
  cursor: default;
}
.exam-report__details {
  margin-top: 16px;
  border-top: 1px solid var(--student-border);
}
.exam-report__details summary {
  display: flex;
  align-items: center;
  gap: 8px;
  min-height: 52px;
  cursor: pointer;
  font-size: 14px;
  font-weight: 600;
  list-style: none;
}
.exam-report__details summary::-webkit-details-marker {
  display: none;
}
.exam-report__details summary::after {
  content: '＋';
  margin-left: auto;
  color: var(--student-muted);
}
.exam-report__details[open] summary::after {
  content: '−';
}
.exam-report__details summary span {
  font-size: 12px;
  font-weight: 400;
  color: var(--student-muted);
}
.exam-report :deep(.cause-trends) {
  margin: 0;
  padding: 0;
  border: 0;
  box-shadow: none;
}
.exam-report :focus-visible {
  outline: 3px solid var(--student-primary);
  outline-offset: 3px;
}
@media (max-width: 400px) {
  .exam-report__tabs button {
    font-size: 14px;
  }
  .exam-report__count {
    order: 3;
    width: 100%;
  }
  .exam-report__picker {
    padding: 12px;
  }
}
</style>
