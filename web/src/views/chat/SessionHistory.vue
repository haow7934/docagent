<template>
  <!-- 收起时销毁内容：某一条的「⋯」菜单还开着的话，跟着一起关掉 -->
  <el-popover
      v-model:visible="visible"
      trigger="click"
      placement="bottom-start"
      :width="340"
      :offset="18"
      :show-arrow="false"
      :persistent="false"
      popper-class="card-popper"
      @show="fetchSessions"
  >
    <template #reference>
      <el-button text :icon="HistoryIcon" title="历史会话" />
    </template>

    <div class="session-list" v-loading="sessionsLoading">
      <section v-for="group in groups" :key="group.name" class="session-group">
        <p class="group-caption" :title="group.name">{{ group.name }}</p>
        <p v-if="!sessionsLoading && !group.sessions.length" class="group-empty">暂无会话</p>
        <div
            v-for="session in group.sessions"
            :key="session.sessionId"
            class="session-item"
            :class="{ active: session.sessionId === sessionId }"
            role="button"
            tabindex="0"
            @click="open(session)"
            @keyup.enter="open(session)"
        >
          <span class="session-title" :title="session.title">{{ session.title }}</span>
          <span class="session-time">{{ new Date(session.updatedAt).toLocaleDateString() }}</span>
          <SessionMenu :session="session" :document-id="documentId" class="session-menu" />
        </div>
      </section>
    </div>
  </el-popover>
</template>

<script setup>
/** AI 助手标题栏上的历史会话：列关联当前文档的和没有关联文档的，没打开文档时只列没有关联的。点一条就切过去 */
import { ref, computed } from 'vue'
import { useAgentChat } from '../../composables/useAgentChat'
import { useAgentSessions } from '../../composables/useAgentSessions'
import HistoryIcon from '../components/HistoryIcon.vue'
import SessionMenu from './SessionMenu.vue'

const props = defineProps({
  /** 打开着的文档，停在文档库时为空 */
  documentId: { type: String, default: '' }
})

const { sessionList, sessionsLoading, fetchSessions } = useAgentSessions()
const { sessionId, openSession } = useAgentChat()

const groups = computed(() => {
  const unlinked = sessionList.value.filter(s => !s.documentId)
  if (!props.documentId) return [{ name: '历史会话', sessions: unlinked }]
  return [
    { name: '当前文档', sessions: sessionList.value.filter(s => s.documentId === props.documentId) },
    { name: '其他会话', sessions: unlinked }
  ]
})

const visible = ref(false)

const open = (session) => {
  visible.value = false
  if (session.sessionId !== sessionId.value) openSession(session.sessionId)
}
</script>

<style scoped>
.session-list {
  max-height: 440px;
  min-height: 60px;
  padding: 6px;
  overflow-y: auto;
}

.session-group + .session-group {
  margin-top: 6px;
  padding-top: 6px;
  border-top: 1px solid var(--border);
}

.group-caption {
  padding: 0 10px;
  overflow: hidden;
  color: var(--text-primary);
  font-size: 12px;
  font-weight: 500;
  line-height: 28px;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.group-empty {
  padding: 0 10px;
  color: var(--text-muted);
  font-size: 12px;
  line-height: 32px;
}

.session-item {
  position: relative;
  display: flex;
  align-items: center;
  gap: 12px;
  height: 36px;
  padding: 0 10px;
  margin-bottom: 1px;
  color: var(--text-secondary);
  font-size: 13px;
  outline: none;
  border-radius: 8px;
  cursor: pointer;
}

.session-item:hover,
.session-item:focus-visible {
  background: var(--bg-hover);
}

.session-item.active {
  color: var(--brand);
  font-weight: 500;
  background: color-mix(in srgb, var(--brand) 9%, transparent);
}

.session-title {
  flex: 1;
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.session-time {
  flex: none;
  color: var(--text-muted);
  font-size: 11px;
  font-weight: 400;
}

/* 鼠标移上来时，日期的位置换成「⋯」 */
.session-menu {
  position: absolute;
  right: 6px;
  opacity: 0;
}

.session-item:hover .session-menu,
.session-item:focus-within .session-menu {
  opacity: 1;
}

.session-item:hover .session-time,
.session-item:focus-within .session-time {
  visibility: hidden;
}

.session-menu :deep(.el-button) {
  width: 26px;
  height: 26px;
  padding: 0;
  color: var(--text-muted);
}
</style>
