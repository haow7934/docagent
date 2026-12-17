<template>
  <div>
    <div class="global-ai-fab" @click="toggle">◈</div>

    <el-drawer
        v-model="isVisible"
        size="400px"
        :modal="false"
        :with-header="false"
        class="global-ai-drawer"
    >
      <div class="chat-layout">
        <div class="drawer-header">
          <div class="header-title">
            <div class="ai-icon-wrapper">◈</div>
            <span>文档助理</span>
          </div>

          <div class="header-actions">
            <el-select v-model="currentModel" size="small" placeholder="模型" style="width: 120px;">
              <el-option v-for="m in modelOptions" :key="m.code" :label="m.name" :value="m.code" />
            </el-select>
            <el-button link icon="Plus" title="新建对话" @click="handleNewSession" />
            <el-button link icon="Close" title="收起" @click="toggle" />
          </div>
        </div>

        <div class="chat-scroll-area" ref="scrollArea" v-loading="historyLoading">
          <div class="message-row ai" v-if="!messages.length">
            <div class="avatar-box ai-avatar">◈</div>
            <div class="bubble ai-bubble">
              你好，我是文档助理。可以让我管理文档，或在文件里查找内容。
            </div>
          </div>

          <template v-for="(msg, i) in messages" :key="i">
            <div :class="['message-row', msg.role]">
              <div class="avatar-box" :class="msg.role === 'user' ? 'user-avatar' : 'ai-avatar'">
                <el-icon v-if="msg.role === 'user'" size="16" color="#fff"><User /></el-icon>
                <template v-else>◈</template>
              </div>

              <div v-if="msg.role === 'user'" class="message-content">
                <div class="bubble user-bubble preserve-format">{{ msg.text }}</div>
              </div>
              <div v-else class="message-content bubble ai-bubble" :class="{ 'needs-room': msg.approvals?.length || msg.question }">
                <ChatMessage :message="msg" />
              </div>
            </div>
          </template>

          <div v-if="isThinking" class="message-row ai">
            <div class="avatar-box ai-avatar">◈</div>
            <div class="message-content">
              <AgentSteps :steps="steps" />
              <div class="bubble ai-bubble thinking">
                <el-icon class="is-loading"><Loading /></el-icon> 处理中…
              </div>
            </div>
          </div>
        </div>

        <div class="input-area">
          <div class="input-wrapper" :class="{ 'is-focused': isInputFocused }">
            <input
                v-model="userInput"
                class="custom-input"
                placeholder="让我查点东西、整理文件…"
                @keyup.enter="handleSend"
                @focus="isInputFocused = true"
                @blur="isInputFocused = false"
            />
            <div class="send-btn" :class="{ active: userInput.trim().length > 0 }" title="发送（Enter）" @click="handleSend">
              <el-icon size="18"><EnterIcon /></el-icon>
            </div>
          </div>
        </div>
      </div>
    </el-drawer>
  </div>
</template>

<script setup>
import { ref, watch, nextTick } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { useAgentChat } from '../../composables/useAgentChat'
import { useAiModels } from '../../composables/useAiModels'
import AgentSteps from './AgentSteps.vue'
import ChatMessage from './ChatMessage.vue'
import EnterIcon from './EnterIcon.vue'

const { messages, steps, isThinking, historyLoading, startNewSession, loadHistory, ask } = useAgentChat()
const { modelOptions, currentModel } = useAiModels()

const isVisible = ref(false)
const toggle = () => { isVisible.value = !isVisible.value }

const userInput = ref('')
const isInputFocused = ref(false)

// 抽屉的内容要打开了才渲染，滚动区也是那时才有
const scrollArea = ref(null)

const scrollToBottom = () => {
  nextTick(() => {
    if (scrollArea.value) scrollArea.value.scrollTop = scrollArea.value.scrollHeight
  })
}

watch(messages, scrollToBottom, { deep: true })
// 打开时才拉历史：没打开过抽屉的人不该为它付一次请求
watch(isVisible, (open) => { if (open && !messages.value.length) loadHistory() })

const handleSend = async () => {
  const task = userInput.value.trim()
  if (!task || isThinking.value) return
  userInput.value = ''

  await ask({ task, model: currentModel.value })
}

const handleNewSession = () => {
  ElMessageBox.confirm('开始新对话？当前对话将被清空。', '新对话', {
    confirmButtonText: '确定', cancelButtonText: '取消', type: 'warning'
  }).then(() => {
    startNewSession()
    ElMessage.success('已开始新对话')
  }).catch(() => {})
}
</script>

<style scoped>
.preserve-format { white-space: pre-wrap !important; }

:deep(.el-drawer__body) { padding: 0; overflow: hidden; }

/* 悬浮球 */
.global-ai-fab {
  position: fixed; bottom: 40px; right: 40px; width: 52px; height: 52px;
  border-radius: 50%; background: var(--brand); color: white;
  display: flex; justify-content: center; align-items: center;
  box-shadow: 0 4px 16px color-mix(in srgb, var(--brand) 30%, transparent); cursor: pointer; z-index: 9999; transition: all 0.25s;
}
.global-ai-fab:hover { transform: scale(1.06); background: var(--brand-strong); }

.chat-layout { display: flex; flex-direction: column; height: 100%; background: var(--bg-sunken); }

.drawer-header {
  height: 56px; padding: 0 16px; background: #fff;
  display: flex; justify-content: space-between; align-items: center;
  border-bottom: 1px solid var(--border); z-index: 10;
}
.header-title { display: flex; align-items: center; gap: 8px; font-size: 15px; font-weight: 500; color: var(--text-primary); }
.ai-icon-wrapper {
  width: 24px; height: 24px; background: var(--brand); border-radius: 6px;
  color: #fff; font-size: 13px;
  display: flex; justify-content: center; align-items: center;
}
.header-actions { display: flex; align-items: center; gap: 4px; }
.header-actions .el-button { padding: 4px; font-size: 16px; }

.chat-scroll-area { flex: 1; overflow-y: auto; padding: 20px; display: flex; flex-direction: column; gap: 16px; }

.message-row { display: flex; gap: 12px; align-items: flex-start; }
.message-row.user { flex-direction: row-reverse; }
.message-content { max-width: 78%; display: flex; flex-direction: column; gap: 6px; }
.message-content.needs-room { max-width: 100%; }

.avatar-box { width: 32px; height: 32px; border-radius: 50%; display: flex; justify-content: center; align-items: center; flex-shrink: 0; }
.ai-avatar { border-radius: 9px; background: var(--brand); color: #fff; font-size: 17px; box-shadow: 0 2px 6px color-mix(in srgb, var(--brand) 20%, transparent); }
.user-avatar { background: var(--text-secondary); box-shadow: 0 2px 6px rgba(20, 20, 19, 0.12); }

.bubble { padding: 10px 14px; font-size: 14px; line-height: 1.5; border-radius: 8px; word-break: break-word; }
.user-bubble { background: var(--bg-sunken); color: var(--text-primary); border-top-right-radius: 2px; }
.ai-bubble { background: #fff; color: var(--text-primary); border-top-left-radius: 2px; border: 1px solid var(--border); }
.ai-bubble.thinking { color: var(--text-muted); display: flex; align-items: center; gap: 6px; background: var(--bg-sunken); }

.input-area { background: #fff; padding: 14px 16px; border-top: 1px solid var(--border); }
.input-wrapper {
  display: flex; align-items: center; background: var(--bg-sunken); border-radius: 20px;
  padding: 4px 4px 4px 14px; border: 1px solid transparent; transition: all 0.2s;
}
.input-wrapper.is-focused { border-color: var(--brand); background: #fff; box-shadow: 0 0 0 2px color-mix(in srgb, var(--brand) 10%, transparent); }
.custom-input { flex: 1; border: none; background: transparent; outline: none; font-size: 14px; color: var(--text-primary); }
.send-btn {
  width: 28px; height: 28px; border-radius: 50%; background: var(--border); color: #fff;
  display: flex; justify-content: center; align-items: center; cursor: not-allowed; transition: all 0.2s;
}
.send-btn.active { background: var(--brand); cursor: pointer; }
.send-btn.active:hover { background: var(--brand-strong); }
</style>
