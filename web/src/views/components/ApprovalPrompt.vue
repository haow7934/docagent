<template>
  <div class="prompt-card" ref="root" tabindex="0" @keydown="handleKeydown">
    <div class="prompt-card-head">
      <el-icon><WarnTriangleFilled /></el-icon>
      <span class="head-title">需要你的批准</span>
    </div>

    <div class="prompt-calls">
      <div v-for="call in approvals" :key="call.toolCallId" class="call">
        <div class="call-name">{{ TOOL_LABELS[call.toolName] || call.toolName }}</div>
        <div v-for="param in paramsOf(call)" :key="param.label" class="call-param">
          <span class="param-label">{{ param.label }}</span>
          <span class="param-value">{{ param.value }}</span>
        </div>
      </div>
    </div>

    <div class="prompt-question">是否继续？</div>
    <div class="prompt-card-options">
      <button
          v-for="(option, i) in OPTIONS"
          :key="option.value"
          class="prompt-card-option"
          :class="[option.value, { selected: cursor === i }]"
          type="button"
          @mouseenter="cursor = i"
          @click="emit(option.value)"
      >
        <span class="option-caret">{{ cursor === i ? '❯' : '' }}</span>
        <span class="option-index">{{ i + 1 }}.</span>
        <span>{{ option.label }}</span>
      </button>
    </div>
  </div>
</template>

<script setup>
import { ref, onMounted } from 'vue'
import { documentTitle } from '../../composables/useDocuments'
import { TOOL_LABELS } from '../../utils/toolLabels'

defineProps({
  approvals: { type: Array, required: true }
})

const emit = defineEmits(['approve', 'deny'])

const OPTIONS = [
  { value: 'approve', label: '是，执行' },
  { value: 'deny', label: '否，不执行' }
]

const PARAM_LABELS = { documentId: '文档', versionNumber: '版本' }

const root = ref(null)
const cursor = ref(0)

/** 文档显示标题；查不到标题时显示 id，不能让人批准一个看不出对象的操作 */
const paramsOf = (call) => Object.entries(call.params || {}).map(([key, value]) => ({
  label: PARAM_LABELS[key] || key,
  value: key === 'documentId' ? documentTitle(value) || value : value
}))

function handleKeydown(e) {
  if (e.key === 'ArrowDown' || e.key === 'ArrowUp') {
    e.preventDefault()
    const step = e.key === 'ArrowDown' ? 1 : OPTIONS.length - 1
    cursor.value = (cursor.value + step) % OPTIONS.length
  } else if (e.key === 'Enter') {
    e.preventDefault()
    emit(OPTIONS[cursor.value].value)
  } else if (e.key === 'Escape') {
    e.preventDefault()
    emit('deny')
  } else if (e.key >= '1' && e.key <= String(OPTIONS.length)) {
    e.preventDefault()
    emit(OPTIONS[Number(e.key) - 1].value)
  }
}

onMounted(() => {
  root.value?.focus({ preventScroll: false })
})
</script>

<style scoped>
.prompt-card:focus-visible {
  border-color: var(--brand);
  box-shadow: 0 0 0 3px color-mix(in srgb, var(--brand) 14%, transparent);
}

.head-title {
  font-weight: 500;
}

.prompt-calls {
  display: flex;
  flex-direction: column;
  gap: 10px;
  padding: 10px 12px;
  border-radius: 8px;
  background: var(--bg-sunken);
  border: 1px solid var(--border);
  font-size: 13px;
  line-height: 1.6;
}

.call-name {
  color: var(--text-primary);
  font-weight: 500;
}

.call-param {
  display: flex;
  gap: 10px;
  align-items: baseline;
}

.param-label {
  flex: 0 0 auto;
  color: var(--text-muted);
}

.param-value {
  flex: 1 1 auto;
  min-width: 0;
  color: var(--text-secondary);
  word-break: break-all;
}

.prompt-question {
  font-size: 14px;
  color: var(--text-primary);
  line-height: 1.4;
}

.prompt-card-option.selected {
  background: var(--ink-soft);
  color: var(--text-primary);
}

.prompt-card-option.selected.deny {
  background: var(--danger-soft);
  color: var(--danger);
}

.option-caret {
  flex: 0 0 12px;
  color: var(--brand);
  font-size: 12px;
}

.prompt-card-option.selected.deny .option-caret {
  color: var(--danger);
}
</style>
