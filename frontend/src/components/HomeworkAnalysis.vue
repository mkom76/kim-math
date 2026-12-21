<script setup lang="ts">
import type { HomeworkSummary } from '@/api/client'

defineProps<{ homework: HomeworkSummary }>()
function rate(correct: number | null, attempted: number | null) {
  if (correct == null || !attempted) return '—'
  return Math.round(correct * 1000 / attempted) / 10 + '%'
}
</script>

<template>
  <section v-if="homework.analysis" class="hw-results" aria-label="숙제 완성도와 오답 유형">
    <div class="metrics">
      <div>숙제 완성도<strong>{{ homework.completion }}%</strong>
        <small>전체 {{ homework.questionCount }}문항 기준</small>
      </div>
      <div>정답률<strong>{{ rate(homework.analysis.correct, homework.analysis.attempted) }}</strong>
        <small>{{ homework.analysis.attempted == null ? '번호 확인 필요' : '푼 ' + homework.analysis.attempted + '문항 기준' }}</small>
      </div>
    </div>
    <div class="summary">
      <span v-if="homework.analysis.correct != null">정답 <b>{{ homework.analysis.correct }}개</b></span>
      <span>오답 <b>{{ homework.incorrectCount }}개</b></span>
      <span>미풀이 <b>{{ homework.unsolvedCount ?? 0 }}개</b></span>
    </div>
    <div v-if="homework.analysis.incomplete" class="warning">
      문항 번호와 검사 기록이 맞지 않아 정답률을 표시하지 않았습니다.
      <span v-if="homework.analysis.unmatched.length">확인할 번호 {{ homework.analysis.unmatched.join(', ') }}</span>
    </div>
    <template v-if="homework.analysis.types.length">
      <div class="title"><strong>오답 유형</strong><small>오답 많은 순</small></div>
      <table aria-label="유형별 오답과 정답률">
        <thead><tr><th>유형 · 오답 번호</th><th>오답</th><th>정답률</th></tr></thead>
        <tbody>
          <tr v-for="(item, i) in homework.analysis.types" :key="i">
            <td>{{ item.type }}<small>{{ item.numbers.join(', ') }}번</small></td>
            <td><b>{{ item.numbers.length }}개</b></td>
            <td>{{ rate(item.correct, item.attempted) }}<small v-if="item.attempted">{{ item.correct }}/{{ item.attempted }} 정답</small></td>
          </tr>
        </tbody>
      </table>
    </template>
    <div v-else-if="!homework.analysis.incomplete && !homework.incorrectCount" class="note">
      {{ homework.analysis.attempted ? '푼 문항은 모두 맞혔습니다.' : '아직 푼 문항이 없습니다.' }}
    </div>
    <div v-if="homework.analysis.unclassified.length" class="note">유형 미확정 오답 · {{ homework.analysis.unclassified.join(', ') }}번</div>
    <div v-if="homework.unsolvedQuestions" class="note">미풀이 · {{ homework.unsolvedQuestions.split(',').join(', ') }}번</div>
    <div v-if="homework.dueDate" class="note">마감일 · {{ homework.dueDate }}</div>
  </section>
</template>

<style scoped>
.hw-results { container-type:inline-size; font-size:14px; line-height:1.5; color:var(--student-ink,#20324a); overflow-wrap:anywhere; text-align:left }
.metrics,.summary,.title { display:flex; align-items:center }
.metrics { padding:15px 0; background:#eff6ff; border-radius:12px; color:#345779 }
.metrics div { flex:1; text-align:center; font-weight:600 }
.metrics div+div { border-left:1px solid #cddff2 }
.metrics strong { display:block; font-size:25px; color:#175db2; font-variant-numeric:tabular-nums }
.hw-results small { display:block; color:#596e85; font-weight:400; font-size:12px }
.summary { justify-content:center; flex-wrap:wrap; gap:5px 20px; margin:12px 0 20px }
.title { justify-content:space-between; font-size:16px; margin:12px 0 8px }
table { width:100%; border-collapse:collapse; table-layout:fixed; font-size:14px }
th,td { text-align:right; padding:10px 6px; border-bottom:1px solid #e3eaf1; font-variant-numeric:tabular-nums }
th { font-size:12px; color:#52677f; background:#f6f8fb }
th:first-child,td:first-child { text-align:left; padding-left:10px; word-break:keep-all }
th:nth-child(2) { width:42px }
th:last-child { width:70px }
td b { color:#b14125 }
.note,.warning { margin-top:10px; color:#536680; font-size:13px }
.warning { color:#9c440a }
@container (max-width:330px) { .summary { gap:6px 10px } td,th { padding:8px 3px } table { font-size:13px } }
</style>
