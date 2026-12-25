<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import type { HomeworkRound } from '@/api/client'

type RecordRow = {
  unitRound?: HomeworkRound | null
  title?: string
  homeworkTitle?: string
  id?: number
  completion?: number | null
}
type Part = HomeworkRound['parts'][number]
const props = defineProps<{ records: RecordRow[]; guardian?: boolean }>()
const choice = ref('')
const limit = ref(4)
const history = ref(false)
const all = computed(() =>
  props.records
    .flatMap((r, i) =>
      r.unitRound
        ? [
            {
              ...r.unitRound,
              id: r.id ?? -i,
              title: r.homeworkTitle || r.title || '숙제',
              completion: r.completion,
            },
          ]
        : [],
    )
    .sort((a, b) => (b.date || '').localeCompare(a.date || '') || b.id - a.id),
)
const subjects = computed(() => Array.from(new Set(all.value.map((r) => r.subject))))
const subject = computed(() =>
  subjects.value.includes(choice.value) ? choice.value : subjects.value[0],
)
const rounds = computed(() =>
  all.value.filter((r) => r.subject === subject.value).slice(0, limit.value || undefined),
)
const open = ref<string[]>([])
watch(rounds, () => {
  open.value = []
})
function toggle(key: string) {
  open.value = open.value.includes(key) ? open.value.filter((x) => x !== key) : [...open.value, key]
}
function stats(parts: Part[]) {
  let attempted = 0,
    wrong = 0,
    skipped = 0
  for (const p of parts) {
    attempted += p.attempted
    wrong += p.wrong.length
    skipped += p.skipped
  }
  const correct = attempted - wrong,
    total = attempted + skipped
  return {
    attempted,
    wrong,
    skipped,
    correct,
    total,
    accuracy: attempted ? Math.round((100 * correct) / attempted) + '%' : '—',
    completion: total ? Math.round((100 * correct) / total) : 0,
  }
}
const records = computed(() => rounds.value.map((r) => ({ ...r, ...stats(r.parts) })))
const total = computed(() => stats(rounds.value.flatMap((r) => r.parts)))
const average = computed(() =>
  Math.round(records.value.reduce((s, r) => s + r.completion, 0) / records.value.length),
)
type Entry = Part & { round: number }
function groups(items: Entry[], field: 'unit' | 'middle' | 'type', parent = '') {
  const groups = new Map<string, Entry[]>()
  for (const p of items) {
    const list = groups.get(p[field]) ?? []
    list.push(p)
    groups.set(p[field], list)
  }
  return Array.from(groups, ([name, items]) => ({
    name,
    items,
    parent,
    key: JSON.stringify([parent, name]),
    ...stats(items),
    repeats: new Set(items.filter((p) => p.wrong.length).map((p) => p.round)).size,
  }))
}
const units = computed(() =>
  groups(
    rounds.value.flatMap((r, round) => r.parts.map((p) => ({ ...p, round }))),
    'unit',
  ).map((u) => ({ ...u, children: groups(u.items, 'middle', u.key) })),
)
const topics = computed(() =>
  units.value
    .flatMap((u) => u.children)
    .filter((m) => m.name && m.wrong)
    .sort((a, b) => b.repeats - a.repeats || b.wrong / b.attempted - a.wrong / a.attempted),
)
const review = computed(() =>
  topics.value.filter((m) => m.repeats >= 2 && m.attempted >= 10).slice(0, 3),
)
const insight = computed(() => {
  const { skipped, attempted, wrong } = total.value
  if (!attempted)
    return '아직 풀이한 문항이 없습니다. 풀 수 있는 문제부터 시작해 어느 부분에서 도움이 필요한지 함께 살펴보겠습니다.'
  if (!wrong)
    return skipped
      ? '풀이한 문제는 모두 맞혔습니다. 남겨 둔 문제를 다시 풀면서 처음에 어디에서 막혔는지 확인해 보면 좋겠습니다.'
      : '선택한 숙제를 빠짐없이 풀고 모두 맞혔습니다. 다음에는 조건이 조금 달라진 문제에서도 배운 내용을 적용해 보면 좋겠습니다.'
  if (!topics.value.length)
    return '오답의 유형이 아직 분류되지 않았습니다. 틀린 문항을 다시 풀면서 처음 놓친 조건을 표시해 두면 복습에 도움이 됩니다.'
  const names = (review.value.length ? review.value : topics.value)
    .slice(0, 2)
    .map((m) => '‘' + m.name + '’')
    .join(', ')
  const tip = /함수|그래프|방정식|부등식/.test(names)
    ? '문장의 조건과 식이나 그래프에 표시한 내용을 짝지어 보며 빠뜨린 조건이 있는지 확인해 보면 좋겠습니다.'
    : /확률|경우|순열|조합/.test(names)
      ? '경우를 나눈 기준을 말로 설명하고 빠지거나 겹친 경우를 찾아보는 연습이 도움이 됩니다.'
      : '틀린 문제끼리 나란히 놓고 처음 판단이 달라진 부분을 표시한 뒤 비슷한 문제로 다시 확인해 보면 좋겠습니다.'
  return (
    (review.value.length
      ? names + ' 유형에서 여러 회차에 걸쳐 오답이 나왔습니다. '
      : names + ' 유형에서 오답이 있었습니다. ') + tip
  )
})
const area = ref<HTMLElement>()
function reveal(parent: string, key: string) {
  history.value = false
  open.value = [parent, key]
  area.value?.scrollIntoView?.({ block: 'start' })
}
</script>
<template>
  <section v-if="rounds.length" class="report" aria-label="숙제 누적 분석">
    <div class="report__tabs">
      <button type="button" :aria-pressed="!history" @click="history = false">
        단원별 누적 분석
      </button>
      <button type="button" :aria-pressed="history" @click="history = true">
        회차별 학습 기록
      </button>
    </div>
    <div class="report__filters">
      <select
        aria-label="과목"
        :value="subject"
        @change="choice = ($event.target as HTMLSelectElement).value"
      >
        <option v-for="s in subjects" :key="s" :value="s">{{ s }}</option>
      </select>
      <div class="report__scope">
        <button
          v-for="n in [4, 8, 0]"
          :key="n"
          type="button"
          :aria-pressed="limit === n"
          @click="limit = n"
        >
          {{ n ? '최근 ' + n + '회' : '전체' }}
        </button>
      </div>
    </div>
    <p class="note">
      {{ guardian ? '최근 숙제 10건 이내 · ' : '' }}분석 가능 {{ rounds.length }}회 · 유형과 채점
      번호를 확인할 수 있는 PDF 숙제만 포함
    </p>
    <div class="metrics">
      <div>
        <span>평균 완성도</span><strong>{{ average }}%</strong>
      </div>
      <div>
        <span>누적 정답률</span><strong>{{ total.accuracy }}</strong>
      </div>
      <div>
        <span>총 오답</span><strong>{{ total.wrong }}개</strong>
      </div>
      <div>
        <span>미풀이</span><strong>{{ total.skipped }}개</strong>
      </div>
    </div>
    <p class="note">
      완성도는 전체 문항 기준의 회차별 평균이며 정답률은 풀이한 {{ total.attempted }}문항
      기준입니다.
    </p>
    <section class="insight">
      <strong>INSIGHT</strong>
      <p>{{ insight }}</p>
      <template v-if="review.length"
        ><h4>다시 살펴볼 유형</h4>
        <button v-for="m in review" :key="m.key" type="button" @click="reveal(m.parent, m.key)">
          {{ m.name }} · {{ m.repeats }}회 오답 ↘
        </button></template
      >
    </section>
    <div ref="area" class="area">
      <template v-if="!history">
        <div class="legend">정답 <span>오답</span> <span>미풀이</span></div>
        <div v-for="u in units" :key="u.key" class="unit">
          <button
            type="button"
            class="row"
            :aria-expanded="open.includes(u.key)"
            @click="toggle(u.key)"
          >
            <b>{{ u.name || '미분류' }} <small v-if="u.attempted < 10">표본 적음</small></b
            ><strong>{{ u.accuracy }} {{ open.includes(u.key) ? '−' : '+' }}</strong>
            <span class="bar"
              ><i :style="{ width: (u.correct / u.total) * 100 + '%' }" /><i
                :style="{ width: (u.wrong / u.total) * 100 + '%' }"
            /></span>
            <small>정답 {{ u.correct }} · 오답 {{ u.wrong }} · 미풀이 {{ u.skipped }}</small
            ><small>풀이 {{ u.attempted }}문항</small>
          </button>
          <div v-if="open.includes(u.key)" class="children">
            <div v-for="m in u.children" :key="m.key">
              <button
                type="button"
                class="row"
                :aria-expanded="open.includes(m.key)"
                @click="toggle(m.key)"
              >
                <b>{{ m.name || '미분류' }}</b
                ><strong>{{ m.accuracy }} {{ open.includes(m.key) ? '−' : '+' }}</strong>
                <small>풀이 {{ m.attempted }} · 오답 {{ m.wrong }} · 미풀이 {{ m.skipped }}</small
                ><small v-if="m.attempted < 10">표본 적음</small>
              </button>
              <div v-if="open.includes(m.key)" class="leaf">
                <div v-for="l in groups(m.items, 'type', m.key)" :key="l.key">
                  <b>{{ l.name || '미분류' }} · {{ l.accuracy }}</b>
                  <template v-for="p in l.items" :key="p.round">
                    <p v-if="p.wrong.length">
                      {{ records[p.round]?.date }} {{ records[p.round]?.title }} · 오답
                      {{ p.wrong.join(', ') }}번
                    </p>
                  </template>
                </div>
              </div>
            </div>
          </div>
        </div>
      </template>
      <template v-else>
        <details v-for="r in records" :key="r.id">
          <summary>
            {{ r.date }} {{ r.title
            }}<small
              >완성도 {{ r.completion }}% · 정답률 {{ r.accuracy }} · 오답 {{ r.wrong }} · 미풀이
              {{ r.skipped }}</small
            >
          </summary>
          <p v-if="!r.wrong">오답 없음</p>
          <template v-for="(p, i) in r.parts" :key="i"
            ><p v-if="p.wrong.length">
              {{ p.type || '미분류' }} · {{ p.wrong.join(', ') }}번
            </p></template
          >
        </details>
      </template>
    </div>
  </section>
</template>
<style scoped>
.report {
  min-width: 0;
  margin-top: 20px;
  color: var(--student-ink);
}
.report__tabs {
  display: flex;
  gap: 8px;
  border-bottom: 1px solid var(--student-border);
  margin-bottom: 18px;
}
.report button {
  min-height: 44px;
  font: inherit;
  cursor: pointer;
}
.report__tabs button {
  flex: 1;
  padding: 12px 8px;
  border: 0;
  border-bottom: 3px solid transparent;
  background: transparent;
  color: var(--student-muted);
  font-size: 15px;
  font-weight: 600;
}
.report__tabs button[aria-pressed='true'] {
  color: var(--student-primary);
  border-bottom-color: var(--student-primary);
}
.report__filters {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 10px;
  margin-bottom: 16px;
}
.report__scope {
  display: flex;
  gap: 4px;
  background: var(--student-background);
  padding: 4px;
  border-radius: 10px;
}
.report__scope button {
  padding: 6px 14px;
  border: 0;
  border-radius: 8px;
  background: transparent;
  color: var(--student-muted);
  font-size: 13px;
}
.report__scope button[aria-pressed='true'] {
  background: var(--student-surface);
  color: var(--student-primary);
  font-weight: 700;
}

.report {
  container-type: inline-size;
  font-size: 14px;
  line-height: 1.55;
  overflow-wrap: anywhere;
  word-break: keep-all;
}
.report select {
  font: inherit;
  font-weight: 600;
  border: 1px solid var(--student-border);
  border-radius: 9px;
  min-height: 44px;
  max-width: 100%;
  padding: 6px 12px;
  background: var(--student-surface);
  color: inherit;
}
.metrics {
  display: grid;
  grid-template-columns: repeat(4, 1fr);
  gap: 10px;
}
.metrics div,
.insight {
  padding: 16px;
  border: 1px solid var(--student-border);
  border-radius: 12px;
  background: var(--student-surface);
}
.metrics span,
small,
.note {
  font-size: 13px;
  color: var(--student-muted);
  font-weight: 400;
}
.metrics strong {
  display: block;
  font-size: 23px;
}
.insight {
  margin: 18px 0;
  background: var(--student-primary-soft);
  border: none;
}
.insight strong {
  letter-spacing: 0.09em;
  color: var(--student-primary);
  font-size: 15px;
  font-weight: 700;
}
.insight p {
  margin: 6px 0;
  line-height: 1.8;
}
.insight h4 {
  margin: 16px 0 6px;
}
.insight button {
  background: var(--student-surface);
  color: var(--student-primary);
  border: none;
  border-radius: 10px;
  padding: 6px 12px;
  margin: 4px 6px 0 0;
}
.area {
  scroll-margin-top: 90px;
}
.unit,
details {
  border-bottom: 1px solid var(--student-border);
}
.row {
  background: none;
  border: 0;
  text-align: left;
  display: grid;
  gap: 6px;
  align-items: center;
  grid-template-columns: minmax(0, 1fr) auto;
  width: 100%;
  padding: 14px 0;
  color: inherit;
}
.row strong {
  color: var(--student-primary);
  text-align: right;
}
.bar {
  display: flex;
  height: 9px;
  border-radius: 9px;
  overflow: hidden;
  background: var(--student-border-strong);
  grid-column: 1/-1;
}
.bar i,
.legend:before {
  background: var(--student-primary);
}
.bar i + i,
.legend span:first-child:before {
  background: var(--student-danger);
}
.legend {
  display: flex;
  align-items: center;
  justify-content: flex-end;
  gap: 6px;
  font-size: 12px;
  color: var(--student-muted);
}
.legend:before,
.legend span:before {
  content: '';
  display: inline-block;
  width: 9px;
  height: 9px;
  border-radius: 3px;
}
.legend span:before {
  margin: 0 5px 0 7px;
  background: var(--student-border-strong);
}
.children {
  padding: 0 12px;
  background: var(--student-background);
  border-radius: 10px;
}
.leaf {
  padding: 10px;
  background: var(--student-surface);
  font-size: 13px;
}
.leaf p {
  color: var(--student-muted);
  margin: 4px 0 10px;
}
summary {
  cursor: pointer;
  padding: 14px 0;
  font-weight: 600;
}
summary small {
  display: block;
  margin-top: 4px;
}
@container (max-width:520px) {
  .metrics {
    grid-template-columns: repeat(2, 1fr);
  }
  .report__scope button {
    padding: 6px 10px;
  }
  .row small {
    font-size: 12px;
  }
}
</style>
