<script setup lang="ts">
import type { PdfQuota } from '@/api/pdfQuota'
defineProps<{ quota: PdfQuota }>()
</script>

<template>
  <div class="pdf-quota" role="status" :class="{ exhausted: !quota.remaining }">
    <strong>오늘 남은 PDF 분석 {{ quota.remaining }} / {{ quota.dailyLimit }}건</strong>
    <span>숙제·시험 합산 · 매일 자정 초기화 (한국 시간)</span>
    <span v-if="quota.limitedBySite">{{ quota.remaining
      ? '사이트 전체 잔여 한도를 반영했습니다.'
      : '오늘 사이트 전체 한도를 모두 사용했습니다.' }}</span>
    <span v-else-if="!quota.remaining">오늘 개인 한도를 모두 사용했습니다.</span>
  </div>
</template>

<style scoped>
.pdf-quota {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 4px 12px;
  margin-bottom: 12px;
  padding: 12px 14px;
  border-radius: 10px;
  background: var(--student-primary-soft);
  color: var(--student-text);
  font-size: 13px;
  word-break: keep-all;
}
.pdf-quota strong {
  font-size: 15px;
  color: var(--student-primary);
}
.exhausted { background: var(--student-danger-soft); }
.exhausted strong { color: var(--student-danger); }
</style>
