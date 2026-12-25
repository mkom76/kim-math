<script setup lang="ts">
import { computed } from 'vue'
import type { Submission } from '@/api/client'

const props = defineProps<{ submissions: Submission[] }>()
const records = computed(() =>
  [...props.submissions].sort(
    (a, b) =>
      (a.submittedAt || a.createdAt || '').localeCompare(b.submittedAt || b.createdAt || '') ||
      (a.id ?? 0) - (b.id ?? 0),
  ),
)
const width = computed(() => Math.max(280, records.value.length * 80 + 40))
const x = (index: number) =>
  records.value.length === 1
    ? width.value / 2
    : 45 + (index * (width.value - 90)) / Math.max(1, records.value.length - 1)
const y = (score: number) => 185 - score * 1.5
function segments(field: 'totalScore' | 'classAverage') {
  const result: { index: number; value: number }[][] = []
  let current: { index: number; value: number }[] = []
  records.value.forEach((record, index) => {
    const value = record[field]
    if (typeof value === 'number' && Number.isFinite(value)) current.push({ index, value })
    else {
      if (current.length) result.push(current)
      current = []
    }
  })
  if (current.length) result.push(current)
  return result
}
const series = computed(() => [
  {
    key: 'score',
    label: '내 점수',
    color: 'var(--student-primary)',
    segments: segments('totalScore'),
  },
  {
    key: 'average',
    label: '반 평균',
    color: 'var(--student-success)',
    segments: segments('classAverage'),
  },
])
const hasScores = computed(() => series.value[0]!.segments.length > 0)
const line = (points: { index: number; value: number }[]) =>
  points.map((p) => `${x(p.index)},${y(p.value)}`).join(' ')
function dateLabel(record: Submission) {
  const date = record.submittedAt || record.createdAt
  return date ? date.slice(5, 10).replace('-', '.') : '날짜 미등록'
}
</script>

<template>
  <section class="score-trend" aria-label="점수 변화 그래프">
    <div v-if="hasScores" class="score-trend__legend">
      <span v-for="item in series.filter((item) => item.segments.length)" :key="item.key"
        ><i :style="{ background: item.color }" />{{ item.label }}</span
      >
    </div>
    <div
      v-if="hasScores"
      class="score-trend__scroll"
      tabindex="0"
      aria-label="점수 변화 그래프, 좌우로 이동할 수 있습니다"
    >
      <svg
        :viewBox="`0 0 ${width} 240`"
        :style="{ minWidth: `${width}px` }"
        role="img"
        aria-label="선택한 시험의 점수 변화. 비공개 점수는 표시하지 않습니다."
      >
        <g v-for="tick in [0, 25, 50, 75, 100]" :key="tick">
          <line x1="35" :x2="width - 20" :y1="y(tick)" :y2="y(tick)" class="score-trend__grid" />
          <text x="28" :y="y(tick) + 4" text-anchor="end">{{ tick }}</text>
        </g>
        <g v-for="(record, index) in records" :key="record.id ?? index">
          <text :x="x(index)" y="212" text-anchor="middle">
            {{ (record.testTitle || record.test?.title || '시험').slice(0, 10) }}
          </text>
          <text :x="x(index)" y="230" text-anchor="middle">{{ dateLabel(record) }}</text>
        </g>
        <g v-for="item in series" :key="item.key">
          <g v-for="(segment, i) in item.segments" :key="i">
            <polyline
              v-if="segment.length > 1"
              :points="line(segment)"
              fill="none"
              :stroke="item.color"
              stroke-width="2.5"
            />
            <circle
              v-for="point in segment"
              :key="point.index"
              :cx="x(point.index)"
              :cy="y(point.value)"
              r="4"
              :fill="item.color"
            >
              <title>
                {{ records[point.index]?.testTitle || '시험' }} · {{ item.label }}
                {{ point.value }}점
              </title>
            </circle>
          </g>
        </g>
      </svg>
    </div>
    <p v-else class="score-trend__empty">
      {{
        records.length ? '점수 통계가 비공개되어 있어요.' : '선택한 반에서 응시한 시험이 없습니다'
      }}
    </p>
    <p v-if="hasScores" class="score-trend__hint">그래프를 좌우로 이동해 확인할 수 있어요.</p>
  </section>
</template>

<style scoped>
.score-trend {
  min-width: 0;
}
.score-trend__legend {
  display: flex;
  gap: 16px;
  flex-wrap: wrap;
  margin: 0 0 12px;
  color: var(--student-text);
  font-size: 13px;
}
.score-trend__legend span {
  display: flex;
  align-items: center;
  gap: 6px;
}
.score-trend__legend i {
  width: 16px;
  height: 3px;
  border-radius: 2px;
}
.score-trend__scroll {
  overflow-x: auto;
}
svg {
  display: block;
  width: 100%;
  height: auto;
}
text {
  font-size: 12px;
  fill: var(--student-muted);
}
.score-trend__grid {
  stroke: var(--student-border);
  stroke-dasharray: 4 4;
}
.score-trend__hint,
.score-trend__empty {
  color: var(--student-muted);
  font-size: 13px;
  line-height: 1.6;
}
</style>
