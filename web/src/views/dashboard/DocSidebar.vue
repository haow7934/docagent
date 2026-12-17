<template>
  <aside class="sidebar">
    <div class="sidebar-top">
      <div class="brand">
        <div class="brand-mark">◈</div>
        <span class="brand-text">DocAgent</span>
      </div>

      <div class="actions">
        <button class="create-btn" type="button" @click="createDoc">
          <el-icon><Plus /></el-icon>
          <span>新建文档</span>
        </button>
        <el-tooltip content="上传 .md 文件" placement="bottom" :show-after="400">
          <button class="upload-btn" type="button" aria-label="上传 .md 文件" @click="fileInputRef.click()">
            <el-icon><Upload /></el-icon>
          </button>
        </el-tooltip>
        <input ref="fileInputRef" type="file" accept=".md,.markdown" class="file-input" @change="onFileSelected" />
      </div>

      <el-input v-model="search" placeholder="搜索文档…" prefix-icon="Search" clearable />
    </div>

    <nav class="doc-list" v-loading="docsLoading">
      <section v-for="group in visibleGroups" :key="group.name">
        <button class="group-header" type="button" @click="collapsed[group.name] = !collapsed[group.name]">
          <el-icon class="group-arrow" :class="{ open: isOpen(group) }"><ArrowRight /></el-icon>
          <span>{{ group.name }}</span>
          <span class="count-badge">{{ group.docs.length }}</span>
        </button>

        <template v-if="isOpen(group)">
          <div
              v-for="doc in group.docs"
              :key="doc.id"
              class="doc-item"
              :class="{ active: doc.id === route.query.doc }"
              role="button"
              tabindex="0"
              @click="openDoc(doc)"
              @keyup.enter="openDoc(doc)"
          >
            <el-icon class="doc-icon"><Document /></el-icon>
            <span class="doc-name" :title="doc.name">{{ doc.name }}</span>
            <span v-if="doc.status === 'processing'" class="doc-status">导入中</span>
            <span v-else-if="doc.status === 'failed'" class="doc-status failed">导入失败</span>
            <DocMenu class="doc-menu" :doc="doc" />
          </div>
          <p v-if="!group.docs.length && !docsLoading" class="group-empty">
            {{ search ? '没有匹配的文档' : group.emptyText }}
          </p>
        </template>
      </section>
    </nav>

    <div class="sidebar-bottom">
      <el-dropdown trigger="click" placement="top-start" @command="logout">
        <div class="user-profile">
          <el-avatar :size="30" class="user-avatar">{{ userName.charAt(0).toUpperCase() }}</el-avatar>
          <span class="username">{{ userName }}</span>
          <el-icon class="more-icon"><MoreFilled /></el-icon>
        </div>
        <template #dropdown>
          <el-dropdown-menu>
            <el-dropdown-item command="logout" icon="SwitchButton" style="color: var(--danger)">退出登录</el-dropdown-item>
          </el-dropdown-menu>
        </template>
      </el-dropdown>
    </div>
  </aside>
</template>

<script setup>
/** 左侧文档栏：新建、上传、搜索，文档分「我的文档」和「与我共享」两组 */
import { ref, reactive, computed, onMounted } from 'vue'
import { useRoute } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { docApi } from '../../api/document'
import { useDocuments } from '../../composables/useDocuments'
import { clearSession, getUserName } from '../../utils/session'
import DocMenu from './DocMenu.vue'

const route = useRoute()
const { docGroups, docsLoading, fetchDocs, openDoc } = useDocuments()

const userName = getUserName()

onMounted(() => fetchDocs())

const search = ref('')
const visibleGroups = computed(() => {
  const keyword = search.value.toLowerCase()
  return docGroups.value.map(group => ({
    ...group,
    docs: group.docs.filter(d => d.name.toLowerCase().includes(keyword))
  }))
})

// 点组名收起或展开。搜索时一律展开，不然搜到了也看不见
const collapsed = reactive({})
const isOpen = (group) => Boolean(search.value) || !collapsed[group.name]

// 填标题建一篇空白文档，建好直接打开
const createDoc = async () => {
  // 点「取消」或关掉弹窗时 prompt 会 reject，这时什么都不做
  const title = await ElMessageBox.prompt('', '新建文档', {
    confirmButtonText: '新建', cancelButtonText: '取消',
    inputPlaceholder: '文档标题', inputPattern: /\S/, inputErrorMessage: '请输入文档标题'
  }).then(({ value }) => value.trim(), () => '')
  if (!title) return

  const { data } = await docApi.createDoc(title)
  await fetchDocs(true)
  openDoc(data)
}

const fileInputRef = ref(null)

const onFileSelected = async (event) => {
  const file = event.target.files[0]
  // 清掉选择，下次选同一个文件才会再触发
  event.target.value = ''
  if (!file) return

  await docApi.uploadDoc(file)
  ElMessage.success(`“${file.name}”已上传，正在导入`)
  fetchDocs(true)
}

const logout = () => {
  clearSession()
  window.location.replace('/login')
}
</script>

<style scoped>
.sidebar {
  display: flex;
  flex: none;
  flex-direction: column;
  overflow: hidden;
  background: var(--bg-sunken);
}

.sidebar-top {
  flex: none;
  padding: 11px 14px 0;
}

.brand {
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 0 4px;
  margin-bottom: 16px;
}

.brand-text {
  color: var(--text-primary);
  font-size: 17px;
  font-weight: 500;
  letter-spacing: -0.2px;
}

.actions {
  display: flex;
  gap: 8px;
  margin-bottom: 10px;
}

.create-btn,
.upload-btn {
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 8px;
  height: 38px;
  color: var(--text-primary);
  font: inherit;
  font-size: 14px;
  font-weight: 500;
  background: var(--bg-app);
  border: 1px solid var(--border);
  border-radius: 10px;
  cursor: pointer;
  transition: 0.18s ease;
}

.create-btn {
  flex: 1;
}

.upload-btn {
  flex: none;
  width: 38px;
}

.create-btn:hover,
.upload-btn:hover {
  background: var(--bg-raised);
  border-color: var(--border-strong);
}

.file-input {
  display: none;
}

.doc-list {
  flex: 1;
  min-height: 0;
  padding: 10px 8px 14px;
  overflow-x: hidden;
  overflow-y: auto;
}

.group-header {
  display: flex;
  align-items: center;
  gap: 6px;
  width: 100%;
  height: 34px;
  padding: 0 6px;
  color: var(--text-secondary);
  font: inherit;
  font-size: 12px;
  font-weight: 500;
  background: transparent;
  border: 0;
  border-radius: 8px;
  cursor: pointer;
}

.group-header:hover {
  background: var(--bg-hover);
}

.group-header .count-badge {
  margin-left: auto;
}

.group-arrow {
  color: var(--text-muted);
  transition: transform 0.15s ease;
}

.group-arrow.open {
  transform: rotate(90deg);
}

.group-empty {
  padding: 6px 8px 12px 24px;
  color: var(--text-muted);
  font-size: 12px;
  line-height: 1.6;
}

.doc-item {
  display: flex;
  align-items: center;
  gap: 8px;
  height: 36px;
  padding: 0 6px 0 10px;
  margin-bottom: 1px;
  color: var(--text-secondary);
  font-size: 13px;
  outline: none;
  border-radius: 8px;
  cursor: pointer;
}

.doc-item:hover,
.doc-item:focus-visible {
  background: var(--bg-hover);
}

.doc-item.active {
  color: var(--brand);
  font-weight: 500;
  background: color-mix(in srgb, var(--brand) 9%, transparent);
}

.doc-icon {
  flex: none;
  font-size: 16px;
}

.doc-name {
  flex: 1;
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.doc-status {
  flex: none;
  color: var(--warning);
  font-size: 11px;
}

.doc-status.failed {
  color: var(--danger);
}

/* 鼠标移上来才显示 */
.doc-menu {
  opacity: 0;
}

.doc-item:hover .doc-menu,
.doc-item:focus-within .doc-menu {
  opacity: 1;
}

.sidebar-bottom {
  flex: none;
  padding: 8px;
  border-top: 1px solid var(--border);
}

.sidebar-bottom :deep(.el-dropdown) {
  width: 100%;
}

.user-profile:hover {
  background: var(--bg-hover);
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
}

.user-avatar {
  color: var(--text-inverse);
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
</style>
