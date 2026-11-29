<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { ElCascader } from 'element-plus'
import {
  getHomeworkQuestionType,
  homeworkTypeOptions,
  matchesHomeworkTypeSearch,
} from '@/utils/homeworkQuestionTypes'

const props = defineProps<{
  modelValue?: string | null
  disabled?: boolean
  subjectId?: string
}>()
const emit = defineEmits<{
  (event: 'update:modelValue', value: string | null): void
}>()
const selected = computed(() => getHomeworkQuestionType(props.modelValue))
const options = computed(() => props.subjectId ? homeworkTypeOptions.filter(option => option.value === props.subjectId) : homeworkTypeOptions)
const unknownType = computed(() => Boolean(props.modelValue) && !selected.value)
const treeVisible = ref(false)
const treeSearch = ref('')
const tree = ref<{ filter: (value: string) => void }>()
watch(treeSearch, value => tree.value?.filter(value))
function treeFilter(keyword: string, data: { value: string; label: string }) {
  return !keyword || matchesHomeworkTypeSearch(getHomeworkQuestionType(data.value)?.path ?? [data.label], keyword)
}
function chooseNode(data: { value: string; children?: unknown[] }) {
  if (data.children?.length || props.disabled) return
  change(data.value)
  treeVisible.value = false
}

function change(value: unknown) {
  if (props.disabled) return
  if (value == null || value === '') {
    emit('update:modelValue', null)
  } else if (typeof value === 'string' && getHomeworkQuestionType(value)) {
    const type = getHomeworkQuestionType(value)!
    if (!props.subjectId || type.path[0] === options.value[0]?.label) emit('update:modelValue', value)
  }
}

function filter(node: { pathLabels: string[] }, keyword: string) {
  return matchesHomeworkTypeSearch(node.pathLabels, keyword)
}
</script>

<template>
  <div class="homework-type-picker">
    <ElCascader
      :model-value="selected?.id ?? null"
      :options="options"
      :props="{ emitPath: false }"
      :disabled="disabled"
      :filter-method="filter"
      popper-class="homework-type-cascader"
      placeholder="과목·단원·유형을 선택하거나 검색하세요"
      aria-label="문항 유형"
      filterable
      clearable
      @change="change"
    />
    <el-button v-if="!disabled" class="tree-button" @click="treeSearch = ''; treeVisible = true">유형트리에서 선택</el-button>
    <p v-if="selected" class="selected-path">선택 유형: {{ selected.path.join(' › ') }}</p>
    <p v-if="unknownType" class="type-notice" role="alert">목록에서 문항 유형을 다시 선택해 주세요.</p>
    <p v-else-if="selected?.proposed" class="type-notice">본문에서 구성한 분류안입니다. 문항과 맞는지 확인해 주세요.</p>
    <p v-else-if="selected?.corrected" class="type-notice">원문 표제를 교정한 유형입니다. 문항과 맞는지 확인해 주세요.</p>
    <el-dialog v-model="treeVisible" title="문항 유형트리" width="min(720px, 94vw)" append-to-body destroy-on-close>
      <p>단원을 펼쳐 가장 구체적인 유형을 선택해 주세요. AI가 제안한 유형도 직접 바꿀 수 있습니다.</p>
      <el-input v-model="treeSearch" placeholder="예: 역함수 구하기" aria-label="유형트리 검색" clearable />
      <el-tree ref="tree" class="type-tree" :data="options" :props="{ label: 'label', children: 'children' }" node-key="value"
        :current-node-key="selected?.id" :default-expanded-keys="options.map(option => option.value)" highlight-current
        :filter-node-method="treeFilter" :expand-on-click-node="true" @node-click="chooseNode" />
      <template #footer><el-button @click="treeVisible = false">닫기</el-button></template>
    </el-dialog>
  </div>
</template>

<style scoped>
.homework-type-picker {
  min-width: 0;
}
.homework-type-picker :deep(.el-cascader) {
  width: 100%;
}
.type-notice {
  margin: 6px 0 0;
  color: var(--el-color-warning-dark-2);
  font-size: 12px;
  line-height: 1.5;
}
.tree-button { margin-top: 8px; }
.selected-path { margin: 8px 0 0; font-size: 12px; line-height: 1.5; overflow-wrap: anywhere; }
.type-tree { margin-top: 12px; max-height: 55vh; overflow: auto; }
.type-tree :deep(.el-tree-node__label) { white-space: normal; line-height: 1.5; }
.type-tree :deep(.el-tree-node__content) { height: auto; min-height: 32px; }
</style>

<style>
.homework-type-cascader .el-cascader-panel {
  max-width: calc(100vw - 32px);
  overflow-x: auto;
}
.homework-type-cascader .el-cascader__suggestion-panel {
  max-width: calc(100vw - 32px);
}
</style>
