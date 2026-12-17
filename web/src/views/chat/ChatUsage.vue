<template>
  <div v-if="usage?.contextTokens" class="chat-usage">
    <el-tooltip
        content="当前会话占用的上下文与上限。占用达到 90% 时，较早的内容会自动压缩"
        placement="top-start">
      <span>上下文 {{ compact(usage.contextTokens) }} / {{ compact(usage.contextWindow) }} · {{ contextPercent }}</span>
    </el-tooltip>
  </div>
</template>

<script setup>
/** 输入框上方：当前会话的上下文占了多少。新会话不显示 */
import { computed } from 'vue'
import { useAgentChat } from '../../composables/useAgentChat'

const { usage } = useAgentChat()

// 12345 → 12.3K
const compactFormat = new Intl.NumberFormat('en', { notation: 'compact', maximumFractionDigits: 1 })
const compact = (count) => compactFormat.format(count)

const contextPercent = computed(() => {
  const value = usage.value.contextTokens / usage.value.contextWindow * 100
  return value < 1 ? '<1%' : `${Math.round(value)}%`
})
</script>

<style scoped>
.chat-usage {
  width: 100%;
  max-width: 800px;
  padding: 0 6px;
  margin-bottom: 8px;
  color: var(--text-muted);
  font-size: 12px;
  font-variant-numeric: tabular-nums;
  white-space: nowrap;
  cursor: default;
}
</style>
