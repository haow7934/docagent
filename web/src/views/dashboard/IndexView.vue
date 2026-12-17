<template>
  <div class="feishu-layout">
    <el-container class="full-height">
      <el-aside :width="sidebarWidth + 'px'" class="feishu-aside">
        <div class="aside-top">
          <div class="brand">
            <div class="logo-box">◈</div>
            <span class="brand-text">DocAgent</span>
          </div>

          <button class="primary-btn" type="button" @click="startNewSession">
            <el-icon><EditPen /></el-icon>
            <span>新对话</span>
            <el-icon class="primary-btn-tail"><Plus /></el-icon>
          </button>

          <div class="doc-list-header">
            <span>对话</span>
            <span class="doc-count">{{ sessionList.length }}</span>
          </div>
        </div>

        <div class="doc-list" v-loading="sessionsLoading">
          <div
              v-for="s in sessionList"
              :key="s.sessionId"
              class="session-item"
              role="button"
              tabindex="0"
              @click="openSession(s.sessionId)"
              @keyup.enter="openSession(s.sessionId)"
          >
            <div class="doc-icon"><el-icon><ChatLineSquare /></el-icon></div>
            <div class="doc-list-content">
              <el-tooltip :content="s.title" placement="right" :show-after="600">
                <div class="doc-name">{{ s.title }}</div>
              </el-tooltip>
              <div class="doc-meta">
                <span>{{ formatTime(s.updatedAt) }}</span>
              </div>
            </div>
            <el-dropdown
                trigger="click"
                placement="bottom-start"
                @click.stop
                @command="(cmd) => handleSessionCommand(cmd, s)"
            >
              <button class="doc-more-btn" type="button" aria-label="对话操作" @click.stop>
                <el-icon><MoreFilled /></el-icon>
              </button>
              <template #dropdown>
                <el-dropdown-menu>
                  <el-dropdown-item command="delete" icon="Delete" style="color: var(--danger)">
                    删除对话
                  </el-dropdown-item>
                </el-dropdown-menu>
              </template>
            </el-dropdown>
          </div>

          <div v-if="!sessionsLoading && sessionList.length === 0" class="doc-empty">
            <el-icon><ChatLineSquare /></el-icon>
            <span>还没有对话</span>
            <button type="button" @click="startNewSession">开始第一个对话</button>
          </div>
        </div>

        <div class="aside-bottom">
          <button v-if="showAIOps" class="utility-item" type="button" @click="router.push('/aiops')">
            <el-icon><Setting /></el-icon>
            <span>智能运维</span>
          </button>
          <el-dropdown trigger="click" placement="top-start" @command="handleUserCommand">
            <div class="user-profile">
              <el-avatar :size="30" class="user-avatar">
                {{ currentUserName.charAt(0).toUpperCase() }}
              </el-avatar>
              <span class="username">{{ currentUserName }}</span>
              <el-icon class="more-icon"><MoreFilled /></el-icon>
            </div>
            <template #dropdown>
              <el-dropdown-menu>
                <el-dropdown-item command="logout" icon="SwitchButton" style="color: var(--danger)">退出登录</el-dropdown-item>
              </el-dropdown-menu>
            </template>
          </el-dropdown>
        </div>
      </el-aside>

      <div class="resizer" @pointerdown.prevent="dragSidebar"></div>

      <el-main class="feishu-main">
        <header class="top-bar">
          <span class="chat-title">{{ chatTitle }}</span>
          <el-tooltip content="文档" placement="bottom" :show-after="400">
            <button class="bar-btn" :class="{ active: panelOpen }" type="button" @click="togglePanel">
              <el-icon><Files /></el-icon>
            </button>
          </el-tooltip>
        </header>

        <div class="workspace" ref="workspaceRef">
          <ChatPane />

          <template v-if="panelOpen">
            <div class="resizer" @pointerdown.prevent="dragPanel"></div>
            <section class="side-panel" :style="{ flexBasis: panelRatio * 100 + '%' }">
              <EditorPane v-if="openDocId" :document-id="openDocId">
                <template #leading>
                  <el-button text icon="ArrowLeft" title="文档库" @click="showLibrary" />
                </template>
              </EditorPane>
              <DocLibrary v-else @open="openDoc" />
            </section>
          </template>
        </div>
      </el-main>
    </el-container>
  </div>
</template>

<script setup>
import { ref, computed, onMounted, defineAsyncComponent } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { agentApi } from '../../api/agent'
import { useAgentChat } from '../../composables/useAgentChat'
import { isAdmin } from '../../utils/jwt'
import { clearSession, getUserName } from '../../utils/session'
import { startDrag } from '../../utils/drag'
import { useAgentSessions } from '../../composables/useAgentSessions'
import ChatPane from '../chat/ChatPane.vue'
import DocLibrary from './DocLibrary.vue'

// tiptap + yjs 有 500 多 KB，只在真的打开一篇文档时才拉
const EditorPane = defineAsyncComponent(() => import('../editor/EditorPane.vue'))

const { sessionList, sessionsLoading, fetchSessions } = useAgentSessions()
const { sessionId, openSession, startNewSession } = useAgentChat()

const route = useRoute()
const router = useRouter()
const currentUserName = getUserName()
// 运维页只给管理员看，而且页面文件不在仓库里时没有这个路由
const showAIOps = isAdmin() && router.getRoutes().some(r => r.path === '/aiops')

const formatTime = (time) => new Date(time).toLocaleDateString()

// 右侧面板开着什么记在地址栏上，刷新和分享链接都能回到同一篇：
// ?doc=<id> 是编辑器，?panel=docs 是文档库，都没有就是关着
const openDocId = computed(() => route.query.doc || '')
const panelOpen = computed(() => Boolean(openDocId.value) || route.query.panel === 'docs')

const openDoc = (id) => router.push({ query: { doc: id } })
const showLibrary = () => router.push({ query: { panel: 'docs' } })
const closePanel = () => router.push({ query: {} })
const togglePanel = () => (panelOpen.value ? closePanel() : showLibrary())

const chatTitle = computed(() => sessionList.value.find(s => s.sessionId === sessionId.value)?.title || '新对话')

// 三栏之间拖动改宽度：侧栏按像素，右侧面板按占比，窗口缩放时对话和面板一起缩
const sidebarWidth = ref(292)
const panelRatio = ref(0.5)
const workspaceRef = ref(null)
// 面板再窄，编辑器工具栏和文档库表头就放不下了
const MIN_CHAT = 360
const MIN_PANEL = 440

const clamp = (value, min, max) => Math.min(Math.max(value, min), max)

const dragSidebar = (event) => {
  const start = sidebarWidth.value
  startDrag(event, 'col-resize', (dx) => { sidebarWidth.value = clamp(start + dx, 200, 480) })
}

const dragPanel = (event) => {
  const total = workspaceRef.value.clientWidth
  const start = panelRatio.value * total
  startDrag(event, 'col-resize', (dx) => {
    panelRatio.value = clamp(start - dx, MIN_PANEL, total - MIN_CHAT) / total
  })
}

onMounted(fetchSessions)

const handleSessionCommand = async (cmd, s) => {
  if (cmd === 'delete') {
    await ElMessageBox.confirm('删除后该对话的记录将无法恢复，是否继续？', '删除对话', {
      confirmButtonText: '删除', cancelButtonText: '取消', type: 'warning'
    })
    await agentApi.deleteSession(s.sessionId)
    // 删的正好是当前会话，别让它留在 localStorage 里被下一条消息接着用
    if (sessionId.value === s.sessionId) startNewSession()
    ElMessage.success('已删除')
    return fetchSessions()
  }
}

const handleUserCommand = (cmd) => {
  if (cmd === 'logout') {
    clearSession()
    window.location.replace('/login')
  }
}
</script>

<style scoped>
.feishu-layout {
  height: 100vh;
  background: var(--bg-app);
}

.full-height {
  height: 100%;
}

.feishu-aside {
  display: flex;
  flex-direction: column;
  overflow: hidden;
  background: var(--bg-sunken);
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

.aside-top {
  flex: none;
  padding: 18px 14px 0;
}

.brand {
  display: flex;
  align-items: center;
  gap: 10px;
  min-height: 40px;
  padding: 0 6px;
  margin-bottom: 14px;
}

.logo-box {
  display: flex;
  align-items: center;
  justify-content: center;
  width: 34px;
  height: 34px;
  color: #fff;
  font-size: 19px;
  background: var(--brand);
  border-radius: 10px;
  box-shadow: 0 5px 12px color-mix(in srgb, var(--brand) 20%, transparent);
}

.brand-text {
  color: var(--text-primary);
  font-size: 17px;
  font-weight: 500;
  letter-spacing: -0.2px;
}

.primary-btn,
.utility-item {
  width: 100%;
  border: 0;
  font: inherit;
  cursor: pointer;
}

.primary-btn {
  display: flex;
  align-items: center;
  gap: 10px;
  height: 42px;
  padding: 0 12px;
  color: var(--text-primary);
  font-size: 14px;
  font-weight: 500;
  background: var(--bg-app);
  border: 1px solid var(--border);
  border-radius: 10px;
  transition: 0.18s ease;
}

.primary-btn:hover {
  background: var(--bg-raised);
  border-color: var(--border-strong);
}

.primary-btn-tail {
  margin-left: auto;
  color: var(--text-muted);
}

.doc-list-header {
  display: flex;
  align-items: center;
  justify-content: space-between;
  height: 40px;
  padding: 0 8px;
  margin-top: 10px;
  color: var(--text-secondary);
  font-size: 12px;
  font-weight: 500;
}

.doc-count {
  min-width: 22px;
  padding: 2px 6px;
  color: var(--text-muted);
  font-size: 11px;
  text-align: center;
  background: var(--bg-hover);
  border-radius: 10px;
}

.doc-more-btn {
  display: flex;
  flex: none;
  align-items: center;
  justify-content: center;
  width: 28px;
  height: 28px;
  padding: 0;
  color: var(--text-muted);
  background: transparent;
  border: 0;
  border-radius: 6px;
  cursor: pointer;
  opacity: 0;
}

.session-item:hover .doc-more-btn,
.doc-more-btn:focus {
  opacity: 1;
}

.doc-more-btn:hover {
  color: var(--text-primary);
  background: var(--bg-hover);
}

.doc-list {
  flex: 1;
  min-height: 0;
  padding: 2px 8px 14px;
  overflow-x: hidden;
  overflow-y: auto;
}

.doc-list::-webkit-scrollbar {
  width: 5px;
}

.doc-list::-webkit-scrollbar-thumb {
  background: var(--border-strong);
  border-radius: 8px;
}

.session-item {
  position: relative;
  display: flex;
  align-items: center;
  gap: 9px;
  min-height: 58px;
  padding: 8px 6px 8px 8px;
  margin-bottom: 2px;
  outline: none;
  border-radius: 9px;
  cursor: pointer;
  transition: background 0.15s ease;
}

.session-item:hover,
.session-item:focus-visible {
  background: var(--bg-hover);
}

.doc-icon {
  display: flex;
  flex: none;
  align-items: center;
  justify-content: center;
  width: 30px;
  height: 34px;
  color: var(--text-muted);
  font-size: 17px;
  background: var(--bg-app);
  border-radius: 7px;
}

.doc-list-content {
  flex: 1;
  min-width: 0;
}

.doc-name {
  overflow: hidden;
  color: var(--text-primary);
  font-size: 13px;
  font-weight: 500;
  line-height: 20px;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.doc-meta {
  display: flex;
  align-items: center;
  gap: 5px;
  overflow: hidden;
  color: var(--text-muted);
  font-size: 10px;
  line-height: 16px;
  white-space: nowrap;
}

.doc-empty {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 8px;
  padding: 44px 12px;
  color: var(--text-muted);
  font-size: 12px;
  text-align: center;
}

.doc-empty > .el-icon {
  font-size: 24px;
}

.doc-empty button {
  padding: 4px 0;
  color: var(--text-primary);
  font: inherit;
  background: transparent;
  border: 0;
  cursor: pointer;
}

.aside-bottom {
  flex: none;
  padding: 8px;
  border-top: 1px solid var(--border);
}

.utility-item {
  display: flex;
  align-items: center;
  gap: 9px;
  height: 38px;
  padding: 0 10px;
  margin-bottom: 2px;
  color: var(--text-secondary);
  font-size: 13px;
  background: transparent;
  border-radius: 8px;
}

.utility-item:hover,
.user-profile:hover {
  background: var(--bg-hover);
}

.aside-bottom :deep(.el-dropdown) {
  width: 100%;
}

.user-profile {
  display: flex;
  align-items: center;
  gap: 9px;
  width: 100%;
  min-height: 42px;
  padding: 6px 8px;
  border-radius: 8px;
  cursor: pointer;
  transition: background 0.15s ease;
}

.user-avatar {
  color: #fff;
  font-weight: 500;
  background: var(--brand);
}

.username {
  flex: 1;
  overflow: hidden;
  color: var(--text-primary);
  font-size: 13px;
  font-weight: 500;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.more-icon {
  color: var(--text-muted);
}

.feishu-main {
  display: flex;
  flex-direction: column;
  padding: 0;
  overflow: hidden;
  background: var(--bg-raised);
}

.top-bar {
  display: flex;
  flex: none;
  align-items: center;
  justify-content: space-between;
  gap: 16px;
  height: 48px;
  padding: 0 12px 0 24px;
  background: #fff;
  border-bottom: 1px solid var(--border);
}

.chat-title {
  overflow: hidden;
  color: var(--text-primary);
  font-size: 14px;
  font-weight: 500;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.bar-btn {
  display: flex;
  flex: none;
  align-items: center;
  justify-content: center;
  width: 32px;
  height: 32px;
  padding: 0;
  color: var(--text-secondary);
  font-size: 17px;
  background: transparent;
  border: 0;
  border-radius: 8px;
  cursor: pointer;
  transition: 0.15s ease;
}

.bar-btn:hover {
  color: var(--text-primary);
  background: var(--bg-hover);
}

.bar-btn.active {
  color: var(--brand);
  background: var(--ink-soft);
}

.workspace {
  display: flex;
  flex: 1;
  min-height: 0;
}

.side-panel {
  display: flex;
  flex: 0 0 50%;
  min-width: 0;
}
</style>
