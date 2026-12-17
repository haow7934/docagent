<template>
  <div v-if="visible.length" class="agent-steps">
    <button v-if="collapsible" type="button" class="steps-toggle" @click="open = !open">
      <el-icon class="toggle-arrow" :class="{ open }"><ArrowRight /></el-icon>
      <span>{{ summary }}</span>
    </button>

    <ol v-if="!collapsible || open" class="step-list">
      <li v-for="(step, i) in visible" :key="i" class="step">
        <div v-if="step.type === 'text'" class="step-text">{{ step.text }}</div>

        <!-- 收起时摘要行显示推理的最后一段，流式输出时能看到它在往下写 -->
        <details v-else-if="step.type === 'reasoning'" class="step-reasoning">
          <summary>
            <span class="step-label">Thinking</span>
            <span class="step-brief">{{ tail(step.text) }}</span>
          </summary>
          <div class="reasoning-text">{{ step.text }}</div>
        </details>

        <details v-else class="step-tool" :class="step.status">
          <summary>
            <el-icon v-if="step.status === 'waiting'" class="status"><Clock /></el-icon>
            <el-icon v-else-if="step.status === 'running'" class="status is-loading"><Loading /></el-icon>
            <el-icon v-else-if="step.status === 'unknown'" class="status"><Remove /></el-icon>
            <el-icon v-else-if="step.status === 'error' || step.status === 'cancelled'" class="status"><Close /></el-icon>
            <el-icon v-else class="status"><Check /></el-icon>
            <span class="step-label">{{ TOOL_LABELS[step.name] || step.name }}</span>
            <span class="step-brief">{{ brief(step) }}</span>
          </summary>
          <div class="tool-detail">
            <code class="tool-name">{{ step.name }}</code>
            <pre v-if="step.args" class="tool-args">{{ pretty(step.args) }}</pre>
            <div v-if="step.message" class="tool-message">{{ step.message }}</div>
          </div>
        </details>
      </li>
    </ol>
  </div>
</template>

<script setup>
import { ref, computed } from 'vue'

const props = defineProps({
  steps: { type: Array, default: () => [] },
  // 答完的消息把步骤收成一行，点开再看；正在跑的展开显示
  collapsible: { type: Boolean, default: false }
})

const open = ref(false)

// 给人看的说法；没列到的工具照原名显示，展开后能看到原名和参数
const TOOL_LABELS = {
  document_list: '查找文档',
  document_search: '搜索文档内容',
  document_read: '读取文档',
  document_create: '新建文档',
  replace_text: '修改文档',
  document_delete: '删除文档',
  document_version_list: '查看版本',
  document_restore: '恢复版本',
  text_analyze: '分析文本',
  web_search: '搜索网页',
  web_fetch: '读取网页',
  ask_user: '向你提问',
  remember: '写入记忆',
  forget: '删除记忆',
  subagent: '交给子任务',
  tool_result_read: '回看工具结果'
}

// 模型常在调用工具前只吐一个换行，这样的正文块不显示
const visible = computed(() => (props.steps || []).filter(
    (s) => s.type === 'tool' || (s.text && s.text.trim())))

const summary = computed(() => {
  const tools = visible.value.filter((s) => s.type === 'tool')
  const failed = tools.filter((s) => s.status === 'error').length
  if (!tools.length) return 'Thinking'
  return failed ? `执行了 ${tools.length} 个步骤，${failed} 个失败` : `执行了 ${tools.length} 个步骤`
})

const tail = (text) => {
  const line = text.replace(/\s+/g, ' ').trim()
  return line.length > 60 ? `…${line.slice(-60)}` : line
}

const parse = (args) => {
  try {
    return JSON.parse(args)
  } catch {
    return null
  }
}

/** 一行里最能认出这次调用的那个参数：读哪篇、搜什么。找不到就不写。 */
function brief(step) {
  const parsed = parse(step.args)
  if (!parsed) return ''
  const value = Object.values(parsed).find(
      (v) => typeof v === 'string' && v.trim())
  if (!value) return ''
  return value.length > 40 ? `${value.slice(0, 40)}…` : value
}

const pretty = (args) => {
  const parsed = parse(args)
  return parsed ? JSON.stringify(parsed, null, 2) : args
}
</script>

<style scoped>
/* min-width:0 一路铺到 step-brief：flex 子项默认 min-width:auto，撑不下也不肯缩，
   一个长 documentId 就能把整块顶出气泡外面。 */
.agent-steps {
  display: flex;
  flex-direction: column;
  gap: 6px;
  min-width: 0;
  max-width: 100%;
  font-size: 13px;
  font-style: normal;
  line-height: 1.6;
}

.steps-toggle {
  display: inline-flex;
  align-self: flex-start;
  align-items: center;
  gap: 4px;
  padding: 2px 6px 2px 2px;
  color: var(--text-muted);
  font: inherit;
  background: transparent;
  border: 0;
  border-radius: 6px;
  cursor: pointer;
}

.steps-toggle:hover {
  color: var(--text-secondary);
  background: var(--bg-sunken);
}

.toggle-arrow {
  transition: transform 0.15s ease;
}

.toggle-arrow.open {
  transform: rotate(90deg);
}

/* 一条细竖线把各步串起来，不再一步一个框 */
.step-list {
  display: flex;
  flex-direction: column;
  gap: 4px;
  min-width: 0;
  margin: 0 0 0 7px;
  padding: 0 0 0 14px;
  list-style: none;
  border-left: 1px solid var(--border);
}

.step {
  min-width: 0;
}

/* 各视图的 .preserve-format 都是 scoped 的，选不中这里，换行得自己写 */
.step-text {
  color: var(--text-secondary);
  white-space: pre-wrap;
  overflow-wrap: anywhere;
}

.step-reasoning > summary,
.step-tool > summary {
  display: flex;
  align-items: center;
  gap: 6px;
  min-width: 0;
  cursor: pointer;
  list-style: none;
}

.step-reasoning > summary::-webkit-details-marker,
.step-tool > summary::-webkit-details-marker {
  display: none;
}

.step-label {
  flex: 0 0 auto;
  color: var(--text-secondary);
}

.step-brief {
  flex: 1 1 auto;
  min-width: 0;
  overflow: hidden;
  color: var(--text-muted);
  text-overflow: ellipsis;
  white-space: nowrap;
}

.step-reasoning[open] .step-brief {
  visibility: hidden;
}

.reasoning-text {
  margin-top: 4px;
  color: var(--text-muted);
  white-space: pre-wrap;
  overflow-wrap: anywhere;
}

.status {
  flex: 0 0 auto;
  font-size: 13px;
  color: var(--text-muted);
}

.step-tool.running .status { color: var(--brand); }
.step-tool.waiting .status { color: var(--warning); }
.step-tool.error .status,
.step-tool.error .step-label { color: var(--danger); }

.step-tool.cancelled .step-label,
.step-tool.unknown .step-label {
  color: var(--text-muted);
}

.step-tool.cancelled .step-label {
  text-decoration: line-through;
}

.tool-detail {
  margin: 4px 0 2px;
  padding: 8px 10px;
  font-size: 12px;
  color: var(--text-secondary);
  background: var(--bg-sunken);
  border-radius: 6px;
}

.tool-name {
  font-family: ui-monospace, SFMono-Regular, Consolas, monospace;
  color: var(--text-muted);
}

.tool-args,
.tool-message {
  margin: 6px 0 0;
  white-space: pre-wrap;
  word-break: break-all;
}

.tool-args {
  font-family: ui-monospace, SFMono-Regular, Consolas, monospace;
}
</style>
