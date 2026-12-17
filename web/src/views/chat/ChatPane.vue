<template>
  <aside class="chat-main">
    <header class="pane-header chat-header">
      <SessionHistory :document-id="documentId" />
      <el-button text :icon="NewChatIcon" title="新会话" @click="startNewSession" />
      <span class="chat-title">{{ sessionTitle }}</span>
      <el-button text icon="DArrowRight" title="收起" @click="emit('collapse')" />
    </header>

    <div class="chat-scroll-area" ref="scrollArea" v-loading="historyLoading">
      <div class="chat-content-container">
        <div v-if="!messages.length" class="pane-greeting">
          <div class="brand-mark">◈</div>
          <h2>有什么可以帮你？</h2>
          <p>{{ documentId ? '可以总结、改写这篇文档，或查找资料补充进去' : '可以查找、对比、新建文档，或联网查找资料' }}</p>
        </div>

        <div v-for="(msg, i) in messages" :key="i" :class="['message-row', msg.role]">
          <UserText v-if="msg.role === 'user'" class="user-bubble" :content="msg.text" />
          <template v-else>
            <div class="brand-mark">◈</div>
            <div class="ai-reply"><ChatMessage :message="msg" /></div>
          </template>
        </div>
      </div>
    </div>

    <div class="chat-input-container">
      <ChatUsage />

      <div v-if="quote" class="quote-chip" :title="quote.text">
        <el-icon><ChatDotRound /></el-icon>
        <span class="quote-text">{{ quote.text }}</span>
        <button type="button" title="取消引用" @click="quote = null"><el-icon><Close /></el-icon></button>
      </div>

      <div class="input-wrapper-inner" :style="{ height: inputHeight + 'px' }">
        <div class="input-resize" title="拖动调整高度" @pointerdown.prevent="dragInput"></div>
        <textarea
            ref="inputRef"
            v-model="userMsg"
            class="chat-input"
            placeholder="输入问题或任务…"
            @keydown.enter.exact.prevent="handleSend"
        ></textarea>
        <button
            type="button"
            class="send-btn"
            :class="{ active: userMsg.trim().length > 0 }"
            title="发送（Enter）"
            @click="handleSend">
          <EnterIcon />
        </button>
      </div>

      <div class="input-toolbar">
        <!-- 跟着中间打开的文档变，发消息时告诉 Agent「这篇」指的是哪篇 -->
        <span class="scope" :title="documentName">
          <el-icon><component :is="documentId ? 'Document' : 'Files'" /></el-icon>
          <span class="scope-name">{{ documentId ? documentName : '全部文档' }}</span>
        </span>

        <el-dropdown trigger="click" placement="top-end" @command="(code) => currentModel = code">
          <button class="model-trigger" type="button">
            <span>{{ currentModelName }}</span>
            <el-icon><ArrowDown /></el-icon>
          </button>
          <template #dropdown>
            <el-dropdown-menu>
              <el-dropdown-item
                  v-for="m in modelOptions"
                  :key="m.code"
                  :command="m.code"
                  :disabled="m.available === false"
              >
                {{ m.name }}
              </el-dropdown-item>
            </el-dropdown-menu>
          </template>
        </el-dropdown>
      </div>

      <div class="ai-hint">AI 也可能出错，重要信息请核实。</div>
    </div>
  </aside>
</template>

<script setup>
/** 右侧的 AI 助手 */
import { ref, computed, nextTick, watch } from 'vue'
import { useAgentChat } from '../../composables/useAgentChat'
import { useAgentSessions } from '../../composables/useAgentSessions'
import { useAiModels } from '../../composables/useAiModels'
import { useDocuments } from '../../composables/useDocuments'
import { startDrag } from '../../utils/drag'
import { withQuote } from '../../utils/quote'
import ChatMessage from '../components/ChatMessage.vue'
import EnterIcon from '../components/EnterIcon.vue'
import NewChatIcon from '../components/NewChatIcon.vue'
import UserText from '../components/UserText.vue'
import ChatUsage from './ChatUsage.vue'
import SessionHistory from './SessionHistory.vue'

const props = defineProps({
  /** 中间打开着的文档，停在文档库时为空 */
  documentId: { type: String, default: '' }
})
const emit = defineEmits(['collapse'])
/** 在编辑器里选中、要随下一条消息发出的文字，{ heading, text } */
const quote = defineModel('quote', { type: Object, default: null })

const { sessionId, messages, isThinking, historyLoading, enterDocument, startNewSession, ask } = useAgentChat()
const { sessionList } = useAgentSessions()
const { docList } = useDocuments()
const { modelOptions, currentModel } = useAiModels()

watch(() => props.documentId, (documentId) => enterDocument(documentId), { immediate: true })

const sessionTitle = computed(() => sessionList.value.find(s => s.sessionId === sessionId.value)?.title || 'AI 助手')
const documentName = computed(() => docList.value.find(d => d.id === props.documentId)?.name)

const userMsg = ref('')
const inputRef = ref(null)

// 引用之后光标进输入框，直接打字
watch(quote, () => nextTick(() => inputRef.value.focus()))

const currentModelName = computed(() => {
  const hit = modelOptions.value.find(m => m.code === currentModel.value)
  return hit ? hit.name : currentModel.value
})

// 拖输入框的上沿改高度，往上拖变高，最高半屏。对话区跟着变矮，
// 原本贴着底看的人拖完还贴着底，最新那条不被挤出视野
const inputHeight = ref(56)
const dragInput = (event) => {
  const start = inputHeight.value
  const area = scrollArea.value
  const atBottom = area.scrollHeight - area.scrollTop - area.clientHeight < 4
  startDrag(event, 'row-resize', (dx, dy) => {
    inputHeight.value = Math.min(Math.max(start - dy, 56), window.innerHeight / 2)
    if (atBottom) scrollToBottom()
  })
}

const handleSend = () => {
  const message = userMsg.value.trim()
  // 历史还没铺上就发，这一轮会被随后到的历史盖掉
  if (!message || isThinking.value || historyLoading.value) return
  const task = quote.value ? withQuote(message, quote.value) : message
  userMsg.value = ''
  quote.value = null
  ask({ task, model: currentModel.value, documentId: props.documentId })
}

const scrollArea = ref(null)

const scrollToBottom = () => {
  nextTick(() => {
    scrollArea.value.scrollTop = scrollArea.value.scrollHeight
  })
}

watch(messages, scrollToBottom, { deep: true })
</script>

<style scoped>
.chat-main { display: flex; flex-direction: column; height: 100%; background: var(--bg-raised); }

.chat-header { gap: 2px; padding: 0 12px; }
.chat-title {
  flex: 1; min-width: 0; margin-left: 6px; overflow: hidden; color: var(--text-primary); font-size: 14px; font-weight: 500;
  text-overflow: ellipsis; white-space: nowrap;
}

.pane-greeting { display: flex; flex-direction: column; align-items: center; gap: 10px; padding: 48px 8px; text-align: center; }
.pane-greeting h2 { margin-top: 6px; font-size: 17px; font-weight: 500; color: var(--text-primary); }
.pane-greeting p { font-size: 13px; line-height: 1.6; color: var(--text-muted); }

.chat-scroll-area { flex: 1; overflow-y: auto; padding: 24px 0 16px; }
.chat-content-container { width: 100%; max-width: 850px; margin: 0 auto; padding: 0 20px; }

.message-row { display: flex; gap: 10px; margin-bottom: 24px; }
.message-row.user { justify-content: flex-end; }
.message-row .brand-mark { width: 24px; height: 24px; margin-top: 1px; font-size: 13px; border-radius: 7px; box-shadow: none; }

.user-bubble {
  max-width: 85%; padding: 10px 14px; color: var(--text-primary); font-size: 14px; line-height: 1.6;
  white-space: pre-wrap; word-break: break-word; background: var(--bg-sunken); border-radius: 12px 4px 12px 12px;
}
.ai-reply {
  flex: 1; min-width: 0; display: flex; flex-direction: column; gap: 12px;
  color: var(--text-primary); font-size: 14px; line-height: 1.75; word-break: break-word;
}

/* 底部输入区。对话滚到它上沿时渐隐，不是一刀切断 */
.chat-input-container {
  position: relative; flex: none;
  display: flex; flex-direction: column; align-items: center;
  padding: 8px 16px 16px; background: var(--bg-raised);
}
.chat-input-container::before {
  content: ''; position: absolute; bottom: 100%; left: 0; right: 0; height: 32px;
  background: linear-gradient(to top, var(--bg-raised), transparent); pointer-events: none;
}
.quote-chip {
  width: 100%; max-width: 800px; display: flex; align-items: center; gap: 6px; margin-bottom: 8px; padding: 6px 8px 6px 10px;
  color: var(--text-secondary); font-size: 12px; background: var(--bg-sunken); border-radius: 8px;
}
.quote-chip .el-icon { flex: none; color: var(--text-muted); }
.quote-text { flex: 1; min-width: 0; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.quote-chip button { display: flex; padding: 3px; background: transparent; border: none; border-radius: 4px; cursor: pointer; }
.quote-chip button:hover { background: var(--bg-hover); }
.input-wrapper-inner {
  position: relative;
  width: 100%; max-width: 800px; background: var(--bg-raised); border-radius: 16px;
  box-shadow: 0 1px 2px color-mix(in srgb, var(--text-primary) 4%, transparent);
  display: flex; align-items: flex-end; gap: 10px;
  padding: 0 10px 0 16px; border: 1px solid var(--border);
  transition: border-color 0.18s ease, box-shadow 0.18s ease;
}
/* 上沿的拖动把手，比边框宽一些好按住 */
.input-resize { position: absolute; top: -5px; left: 16px; right: 16px; height: 10px; cursor: row-resize; }
.input-wrapper-inner:hover { border-color: var(--border-strong); }
.input-wrapper-inner:focus-within {
  border-color: var(--brand);
  box-shadow: 0 0 0 3px color-mix(in srgb, var(--brand) 10%, transparent);
}
.chat-input {
  flex: 1; align-self: stretch; min-width: 0; padding: 15px 0; border: none; outline: none; resize: none;
  font: inherit; font-size: 14px; line-height: 24px; color: var(--text-primary); background: transparent;
}
.chat-input::placeholder { color: var(--text-muted); }

.input-toolbar {
  width: 100%; max-width: 800px; display: flex; align-items: center; justify-content: space-between; gap: 12px;
  margin-top: 8px; padding: 0 2px 0 6px;
}

.scope { display: flex; align-items: center; gap: 5px; min-width: 0; font-size: 12px; color: var(--text-secondary); }
.scope .el-icon { flex: none; font-size: 14px; color: var(--text-muted); }
.scope-name { overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }

.model-trigger {
  display: inline-flex; align-items: center; gap: 5px; height: 28px; padding: 0 8px;
  font-size: 12px; color: var(--text-secondary); white-space: nowrap; background: transparent; border: none;
  border-radius: 8px; cursor: pointer; transition: 0.18s ease;
}
.model-trigger:hover { color: var(--text-primary); background: var(--bg-sunken); }
.model-trigger .el-icon { font-size: 13px; color: var(--text-muted); }

/* 贴着输入框底部，和单行文字对齐 */
.send-btn { margin-bottom: 11px; }
.ai-hint { margin-top: 8px; font-size: 11px; color: var(--text-muted); }
</style>
