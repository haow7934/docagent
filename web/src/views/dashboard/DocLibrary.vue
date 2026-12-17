<template>
  <div class="doc-library">
    <header class="pane-header library-header">
      <h2>文档库</h2>
      <slot name="trailing" />
    </header>

    <div class="library-body" v-loading="docsLoading">
      <section v-for="group in filledGroups" :key="group.name" class="group">
        <h3>{{ group.name }} <span class="count-badge">{{ group.docs.length }}</span></h3>
        <div class="card-grid">
          <div
              v-for="doc in group.docs"
              :key="doc.id"
              class="doc-card"
              role="button"
              tabindex="0"
              @click="openDoc(doc)"
              @keyup.enter.self="openDoc(doc)"
          >
            <div class="card-top">
              <el-icon class="doc-icon"><Document /></el-icon>
              <DocMenu :doc="doc" />
            </div>
            <el-tooltip :content="doc.name" placement="top" :show-after="600">
              <div class="doc-name">{{ doc.name }}</div>
            </el-tooltip>
            <div v-if="doc.status === 'processing'" class="doc-meta importing">导入中</div>
            <el-tooltip v-else-if="doc.status === 'failed'" :content="doc.summary" placement="top">
              <div class="doc-meta failed">导入失败</div>
            </el-tooltip>
            <div v-else class="doc-meta">{{ formatUpdateTime(doc.updateTime) }}</div>
          </div>
        </div>
      </section>

      <div v-if="!filledGroups.length && !docsLoading" class="empty-state">
        <el-icon><Document /></el-icon>
        <span>还没有文档，点击左侧「新建文档」开始</span>
      </div>
    </div>
  </div>
</template>

<script setup>
/** 首页：没打开文档时，中间按卡片列出全部文档。新建、上传、搜索在左侧文档栏 */
import { computed } from 'vue'
import { useDocuments } from '../../composables/useDocuments'
import DocMenu from './DocMenu.vue'

const { docGroups, docsLoading, openDoc } = useDocuments()

const filledGroups = computed(() => docGroups.value.filter(group => group.docs.length))

/** 今天的写到几点几分，今年的写到日，更早的带上年份 */
function formatUpdateTime(updateTime) {
  const time = new Date(updateTime)
  const now = new Date()
  if (time.toDateString() === now.toDateString()) {
    return `今天 ${time.toLocaleTimeString('zh-CN', { hour: '2-digit', minute: '2-digit' })}`
  }
  if (time.getFullYear() === now.getFullYear()) {
    return time.toLocaleDateString('zh-CN', { month: 'long', day: 'numeric' })
  }
  return time.toLocaleDateString('zh-CN', { year: 'numeric', month: 'long', day: 'numeric' })
}
</script>

<style scoped>
.doc-library {
  display: flex;
  flex-direction: column;
  width: 100%;
  height: 100%;
  background: var(--bg-raised);
}

.library-header {
  justify-content: space-between;
  padding: 0 16px 0 24px;
}

.library-header h2 {
  font-size: 15px;
  font-weight: 500;
  color: var(--text-primary);
}

.library-body {
  flex: 1;
  min-height: 0;
  padding: 24px;
  overflow-y: auto;
}

.group + .group {
  margin-top: 32px;
}

.group h3 {
  display: flex;
  align-items: center;
  gap: 8px;
  margin-bottom: 14px;
  color: var(--text-secondary);
  font-size: 13px;
  font-weight: 500;
}

.card-grid {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(200px, 1fr));
  gap: 16px;
}

/* 一屏会有很多张，所以没有边框和分隔线，只放图标、标题、时间 */
.doc-card {
  padding: 16px;
  cursor: pointer;
  background: var(--bg-app);
  border-radius: 12px;
  transition: background 0.18s ease, box-shadow 0.18s ease, transform 0.18s ease;
}

.doc-card:hover,
.doc-card:focus-visible {
  background: var(--bg-raised);
  box-shadow: 0 8px 24px color-mix(in srgb, var(--text-primary) 10%, transparent);
  transform: translateY(-2px);
}

/* 图标和「⋯」按钮四周自带留白，两侧各往外挪一点，看上去才和标题对齐 */
.card-top {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin: 0 -4px 28px -3px;
}

.doc-icon {
  color: var(--brand);
  font-size: 22px;
}

.doc-name {
  overflow: hidden;
  color: var(--text-primary);
  font-size: 14px;
  font-weight: 500;
  line-height: 22px;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.doc-meta {
  color: var(--text-muted);
  font-size: 12px;
  line-height: 18px;
}

.doc-meta.importing {
  color: var(--brand);
}

.doc-meta.failed {
  color: var(--danger);
}
</style>
