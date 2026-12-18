<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import type { PdfRegion } from '@/api/examPdf'

const props = defineProps<{
  image: string
  page: number
  source: string
  side: 'question' | 'solution'
  suggested?: PdfRegion
  suggestedNumber?: PdfRegion
}>()
const emit = defineEmits<{
  confirm: [clip: { source: string; bounds: PdfRegion; printedNumber: PdfRegion; reviewed: true }]
  invalidate: []
}>()
const bounds = ref<PdfRegion>()
const mask = ref<PdfRegion>()
const mode = ref<'bounds' | 'mask'>('bounds')
const drag = ref<{ id: number; x: number; y: number }>()
const draft = ref<PdfRegion>()
const confirmed = ref(false)
const loaded = ref(false)
const sideName = computed(() => props.side === 'question' ? '문제' : '해설')
function invalidate() {
  confirmed.value = false
  emit('invalidate')
}
function cancel() {
  drag.value = undefined
  draft.value = undefined
}
function reset() {
  cancel()
  bounds.value = props.suggested?.page === props.page ? { ...props.suggested } : undefined
  mask.value = bounds.value && props.suggestedNumber?.page === props.page ? { ...props.suggestedNumber } : undefined
  mode.value = bounds.value ? 'mask' : 'bounds'
  invalidate()
}
watch(() => [props.source, props.side, props.page, props.image, props.suggested, props.suggestedNumber], reset, { immediate: true, deep: true })
watch(() => props.image, () => { loaded.value = false })
function point(e: PointerEvent) {
  const rect = (e.currentTarget as HTMLElement).getBoundingClientRect()
  const unit = (v: number) => Math.max(0, Math.min(1, v))
  return { x: unit((e.clientX - rect.left) / rect.width), y: unit((e.clientY - rect.top) / rect.height) }
}
function start(e: PointerEvent) {
  if (!loaded.value || drag.value || e.button !== 0) return
  const el = e.currentTarget as HTMLElement
  el.setPointerCapture(e.pointerId)
  drag.value = { id: e.pointerId, ...point(e) }
  invalidate()
}
function move(e: PointerEvent) {
  const a = drag.value
  if (!a || a.id !== e.pointerId) return
  const b = point(e)
  draft.value = { page: props.page, x: Math.min(a.x, b.x), y: Math.min(a.y, b.y),
    width: Math.abs(a.x - b.x), height: Math.abs(a.y - b.y) }
}
function finish(e: PointerEvent) {
  if (!drag.value || drag.value.id !== e.pointerId) return
  move(e)
  const r = draft.value
  cancel()
  if (!r || r.width < .002 || r.height < .002) return
  if (mode.value === 'bounds') {
    bounds.value = r
    mask.value = undefined
    mode.value = 'mask'
  } else mask.value = r
}
const valid = computed(() => {
  const b = bounds.value, n = mask.value
  return loaded.value && !drag.value && b && n && n.x >= b.x && n.y >= b.y &&
    n.x + n.width <= b.x + b.width + 1e-9 && n.y + n.height <= b.y + b.height + 1e-9 &&
    n.width <= b.width * .25 && n.height <= .06 &&
    n.x <= b.x + b.width * .25 && n.y <= b.y + b.height * .25
})
function confirm() {
  if (!valid.value || !bounds.value || !mask.value || confirmed.value) return
  emit('confirm', { source: props.source, bounds: { ...bounds.value }, printedNumber: { ...mask.value }, reviewed: true })
  confirmed.value = true
}
function style(r: PdfRegion) {
  return { left: r.x * 100 + '%', top: r.y * 100 + '%', width: r.width * 100 + '%', height: r.height * 100 + '%' }
}
</script>

<template>
  <section class="clip">
    <strong>원본 {{ source }}번 · {{ sideName }} · {{ page }}쪽</strong>
    <div class="actions">
      <button type="button" :aria-pressed="mode === 'bounds'" @click="mode = 'bounds'">① {{ sideName }} 영역</button>
      <button type="button" :disabled="!bounds" :aria-pressed="mode === 'mask'" @click="mode = 'mask'">② 번호 가리기</button>
      <button type="button" @click="reset">초기화</button>
    </div>
    <small v-if="bounds && mask">내용이 잘리지 않고 번호만 가려지면 그대로 확인하세요. 수정하려면 위에서 영역을 선택한 뒤 다시 드래그하세요.</small>
    <small v-else>{{ mode === 'bounds' ? sideName + ' 전체를 원래 번호까지 포함해 드래그하세요.' : '왼쪽 위 원래 번호만 드래그하세요. 수식과 배점은 남겨 주세요.' }}</small>
    <div class="paper" @pointerdown="start" @pointermove="move" @pointerup="finish"
      @pointercancel="cancel" @lostpointercapture="cancel">
      <img :key="image" :src="image" :alt="sideName + ' 원본 ' + page + '쪽'" draggable="false" @load="loaded = true" @error="loaded = false; reset()">
      <span v-if="bounds" :style="style(bounds)" />
      <span v-if="mask" class="mask" :style="style(mask)" />
      <span v-if="draft" class="draft" :style="style(draft)" />
    </div>
    <small v-if="mask && !valid && !drag" role="alert">선택한 영역 안에서 왼쪽 위 번호만 작게 지정해 주세요.</small>
    <button type="button" :disabled="!valid || confirmed" @click="confirm">
      {{ confirmed ? '확인 완료' : source + '번 ' + sideName + ' 확인' }}
    </button>
  </section>
</template>

<style scoped>
.clip { display: grid; gap: 10px; min-width: 0; color: #203348 }
.actions { display: flex; flex-wrap: wrap; gap: 6px }
button { background: white; border: 1px solid #b9c8d6; padding: 9px; border-radius: 7px; color: inherit; cursor: pointer }
button[aria-pressed=true], .clip > button:enabled { background: #175ca4; color: white }
button:disabled { opacity: .55; cursor: default }
.paper { position: relative; cursor: crosshair; touch-action: none; user-select: none; outline: 1px solid #b9c8d6 }
img { display: block; width: 100%; pointer-events: none }
span { position: absolute; outline: 2px solid #175ca4; pointer-events: none }
.mask { background: white; outline: 1px dashed #b63c16 }
.draft { background: #175ca42a; outline: 1px dashed #175ca4 }
[role=alert] { color: #a63212 }
</style>
