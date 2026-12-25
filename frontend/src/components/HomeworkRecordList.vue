<script setup lang="ts">
import { computed } from 'vue'
import type { StudentHomework } from '@/api/client'

const props = defineProps<{ records: StudentHomework[] }>()
const sorted = computed(() =>
  [...props.records].sort(
    (a, b) =>
      (b.lessonDate || b.createdAt || '').localeCompare(a.lessonDate || a.createdAt || '') ||
      (b.id ?? 0) - (a.id ?? 0),
  ),
)
const recent = computed(() => sorted.value.slice(0, 3))
const older = computed(() => sorted.value.slice(3))
const date = (value?: string) => value?.slice(0, 10).replace(/-/g, '.') || '미등록'
const completion = (value?: number) =>
  typeof value === 'number' && Number.isFinite(value) ? Math.max(0, Math.min(100, value)) : null
const tone = (value?: number) =>
  value == null ? 'pending' : value >= 80 ? 'good' : value >= 60 ? 'moderate' : 'low'
</script>

<template>
  <section class="homework-records" aria-label="숙제 기록">
    <header class="homework-records__heading">
      <h3>숙제 기록</h3>
      <span v-if="records.length">최근 {{ recent.length }}개 · 전체 {{ records.length }}개</span>
    </header>
    <p v-if="!records.length" class="homework-records__empty">등록된 숙제가 없습니다.</p>
    <template v-else>
      <ul class="homework-records__list">
        <li v-for="record in recent" :key="record.id" class="homework-records__row">
          <div class="homework-records__info">
            <strong>{{ record.homeworkTitle || '숙제명 미등록' }}</strong>
            <p>
              수업 {{ date(record.lessonDate) }} <span>· 기한 {{ date(record.dueDate) }}</span>
            </p>
          </div>
          <div class="homework-records__result" :data-tone="tone(record.completion)">
            <span class="homework-records__completion"
              >완성도
              <strong>{{
                completion(record.completion) == null
                  ? '미입력'
                  : `${completion(record.completion)}%`
              }}</strong></span
            >
            <span
              v-if="completion(record.completion) != null"
              class="homework-records__track"
              aria-hidden="true"
              ><i :style="{ width: `${completion(record.completion)}%` }"
            /></span>
            <small>{{
              record.incorrectCount == null ? '오답 미입력' : `오답 ${record.incorrectCount}개`
            }}</small>
          </div>
        </li>
      </ul>
      <details
        v-if="older.length"
        :key="sorted.map((record) => record.id).join(',')"
        class="homework-records__history"
      >
        <summary>
          상세 기록 보기 <span>이전 {{ older.length }}개</span>
        </summary>
        <ul class="homework-records__list">
          <li v-for="record in older" :key="record.id" class="homework-records__row">
            <div class="homework-records__info">
              <strong>{{ record.homeworkTitle || '숙제명 미등록' }}</strong>
              <p>
                수업 {{ date(record.lessonDate) }} <span>· 기한 {{ date(record.dueDate) }}</span>
              </p>
            </div>
            <div class="homework-records__result" :data-tone="tone(record.completion)">
              <span class="homework-records__completion"
                >완성도
                <strong>{{
                  completion(record.completion) == null
                    ? '미입력'
                    : `${completion(record.completion)}%`
                }}</strong></span
              >
              <span
                v-if="completion(record.completion) != null"
                class="homework-records__track"
                aria-hidden="true"
                ><i :style="{ width: `${completion(record.completion)}%` }"
              /></span>
              <small>{{
                record.incorrectCount == null ? '오답 미입력' : `오답 ${record.incorrectCount}개`
              }}</small>
            </div>
          </li>
        </ul>
      </details>
    </template>
  </section>
</template>

<style scoped>
.homework-records {
  margin-top: 24px;
  color: #303133;
}
.homework-records__heading {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  gap: 12px;
  margin-bottom: 6px;
}
.homework-records__heading h3 {
  margin: 0;
  font-size: 16px;
  font-weight: 600;
}
.homework-records__heading > span {
  color: #909399;
  font-size: 12px;
  white-space: nowrap;
}
.homework-records__list {
  margin: 0;
  padding: 0;
  list-style: none;
}
.homework-records__row {
  display: grid;
  grid-template-columns: minmax(0, 1fr) 112px;
  gap: 20px;
  align-items: center;
  padding: 17px 0;
  border-bottom: 1px solid #ebeef5;
}
.homework-records__info {
  min-width: 0;
}
.homework-records__info > strong {
  font-size: 14px;
  font-weight: 500;
  line-height: 1.6;
  overflow-wrap: anywhere;
}
.homework-records__info p {
  margin: 6px 0 0;
  color: #909399;
  font-size: 12px;
  line-height: 1.7;
}
.homework-records__info p span {
  display: inline-block;
}
.homework-records__result {
  display: grid;
  gap: 6px;
  text-align: right;
  --completion-color: #529b37;
}
.homework-records__result[data-tone='moderate'] {
  --completion-color: #b77913;
}
.homework-records__result[data-tone='low'] {
  --completion-color: #df575b;
}
.homework-records__result[data-tone='pending'] {
  --completion-color: #909399;
}
.homework-records__completion {
  color: #606266;
  font-size: 12px;
  white-space: nowrap;
}
.homework-records__completion strong {
  margin-left: 5px;
  color: var(--completion-color);
  font-size: 16px;
  font-variant-numeric: tabular-nums;
}
.homework-records__track {
  height: 4px;
  overflow: hidden;
  background: #ebeef5;
  border-radius: 3px;
}
.homework-records__track i {
  display: block;
  height: 100%;
  background: var(--completion-color);
  border-radius: inherit;
}
.homework-records__result small {
  color: #909399;
  font-size: 12px;
}
.homework-records__history {
  margin-top: 12px;
}
.homework-records__history summary {
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 14px 12px;
  border: 1px solid #e4e7ed;
  border-radius: 8px;
  background: #fafbfc;
  cursor: pointer;
  list-style: none;
  font-size: 13px;
  font-weight: 500;
}
.homework-records__history summary::-webkit-details-marker {
  display: none;
}
.homework-records__history summary span {
  color: #909399;
  font-size: 12px;
  font-weight: 400;
}
.homework-records__history summary::after {
  content: '+';
  margin-left: auto;
  color: #909399;
  font-size: 18px;
}
.homework-records__history[open] summary::after {
  content: '−';
}
.homework-records__history summary:focus-visible {
  outline: 2px solid #409eff;
  outline-offset: 3px;
}
.homework-records__empty {
  padding: 28px 0;
  color: #909399;
  text-align: center;
  font-size: 14px;
}
@media (max-width: 480px) {
  .homework-records__row {
    grid-template-columns: minmax(0, 1fr) 90px;
    gap: 12px;
  }
  .homework-records__heading {
    flex-wrap: wrap;
    gap: 6px;
  }
  .homework-records__info > strong {
    font-size: 13px;
  }
  .homework-records__info p span {
    display: block;
  }
}
</style>
