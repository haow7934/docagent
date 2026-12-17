<template>
  <div class="workspace">
    <DocSidebar :style="{ width: sidebarWidth + 'px' }" />
    <div class="resizer" @pointerdown.prevent="dragSidebar"></div>

    <main class="doc-area" ref="docAreaRef">
      <EditorPane v-if="openDocId" :document-id="openDocId" @quote="quoteToChat">
        <template #leading>
          <el-button text icon="ArrowLeft" title="文档库" @click="closeDoc" />
        </template>
        <template #trailing>
          <el-button v-if="!chatOpen" text class="open-chat" @click="chatOpen = true"><span class="mark">◈</span>AI 助手</el-button>
        </template>
      </EditorPane>
      <DocLibrary v-else>
        <template #trailing>
          <el-button v-if="!chatOpen" text class="open-chat" @click="chatOpen = true"><span class="mark">◈</span>AI 助手</el-button>
        </template>
      </DocLibrary>
    </main>

    <!-- 收起时只是藏起来：正在跑的任务、没发出去的字都还在 -->
    <div v-show="chatOpen" class="resizer" @pointerdown.prevent="dragChat"></div>
    <ChatPane
        v-show="chatOpen"
        ref="chatRef"
        v-model:quote="quote"
        class="chat-pane"
        :style="{ width: chatWidth + 'px' }"
        :document-id="openDocId"
        @collapse="chatOpen = false" />

    <el-dialog v-model="welcomeOpen" title="欢迎使用 DocAgent" width="420px" align-center>
      <p class="welcome-text">账号已创建。文档库里有一篇《DocAgent 使用手册》，介绍界面、Agent 能力和协作方式。</p>
      <template #footer>
        <el-button @click="welcomeOpen = false">稍后再看</el-button>
        <el-button type="primary" @click="viewManual">查看使用手册</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup>
/** 登录后的主界面：左边是文档栏，中间是编辑器或文档库，右边是 AI 助手 */
import { ref, computed, watch, defineAsyncComponent } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { useDocuments } from '../../composables/useDocuments'
import { startDrag } from '../../utils/drag'
import ChatPane from '../chat/ChatPane.vue'
import DocLibrary from './DocLibrary.vue'
import DocSidebar from './DocSidebar.vue'

// tiptap + yjs 有 500 多 KB，只在真的打开一篇文档时才拉
const EditorPane = defineAsyncComponent(() => import('../editor/EditorPane.vue'))

const route = useRoute()
const router = useRouter()
const { docList, fetchDocs } = useDocuments()

// 打开着哪篇记在地址栏的 ?doc=<id> 上，刷新后还在同一篇；没有就是文档库
const openDocId = computed(() => route.query.doc || '')
const closeDoc = () => router.push({ query: {} })

// 打开着的文档被 Agent 删了，或者不再共享给我，就回到文档库
watch(docList, (docs) => {
  if (openDocId.value && !docs.some(d => d.id === openDocId.value)) closeDoc()
})

// 回到文档库时重新取列表，更新时间和排序。
// 编辑器断开后协同服务才保存最后的改动，所以晚一秒再取
watch(openDocId, (id) => {
  if (!id) setTimeout(() => fetchDocs(true), 1000)
})

// 新账号第一次进来带 ?welcome=<使用手册的 id>，弹窗引过去。读到就从地址栏去掉，刷新和返回都不再弹
const welcomeDocId = route.query.welcome
const welcomeOpen = ref(Boolean(welcomeDocId))
if (welcomeDocId) router.replace({ query: {} })
const viewManual = () => {
  welcomeOpen.value = false
  router.push({ query: { doc: welcomeDocId } })
}

// 左右两栏拖动改宽度，剩下的都给中间。两个最小宽度和样式里的 min-width 一致
const MIN_CHAT = 360
const MIN_DOC_AREA = 440
const chatOpen = ref(true)
const chatWidth = ref(390)
const sidebarWidth = ref(260)
const docAreaRef = ref(null)
const chatRef = ref(null)

// 在编辑器里选中、点了「引用到对话」的文字，随下一条消息发出。换了文档就作废
const quote = ref(null)
const quoteToChat = (selected) => {
  quote.value = selected
  chatOpen.value = true
}
watch(openDocId, () => { quote.value = null })

const clamp = (value, min, max) => Math.min(Math.max(value, min), max)

const dragSidebar = (event) => {
  const start = sidebarWidth.value
  startDrag(event, 'col-resize', (dx) => { sidebarWidth.value = clamp(start + dx, 200, 480) })
}

const dragChat = (event) => {
  // 窗口窄时实际宽度会比设定的小，从实际宽度拖起
  const start = chatRef.value.$el.offsetWidth
  const max = start + docAreaRef.value.offsetWidth - MIN_DOC_AREA
  startDrag(event, 'col-resize', (dx) => { chatWidth.value = clamp(start - dx, MIN_CHAT, max) })
}
</script>

<style scoped>
.workspace {
  display: flex;
  height: 100vh;
  background: var(--bg-app);
}

.doc-area {
  display: flex;
  flex: 1;
  min-width: 440px;
}

.chat-pane {
  min-width: 360px;
}

/* 栏与栏之间的分隔线，也是拖动把手：线 1px，能按住的范围宽一些 */
.resizer {
  position: relative;
  z-index: 5;
  flex: none;
  width: 7px;
  margin: 0 -3px;
  cursor: col-resize;
}

.resizer::after {
  content: '';
  position: absolute;
  top: 0;
  bottom: 0;
  left: 3px;
  width: 1px;
  background: var(--border);
  transition: background 0.15s ease;
}

.resizer:hover::after,
.resizer:active::after {
  background: var(--brand);
}

.open-chat .mark {
  margin-right: 6px;
  color: var(--brand);
  font-size: 15px;
}

.welcome-text {
  margin: 0;
  line-height: 1.7;
  color: var(--text-secondary);
}
</style>
