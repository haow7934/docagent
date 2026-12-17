<template>
  <div class="doc-library" v-loading="loading">
    <header class="library-header">
      <h2>文档 <span class="doc-count">{{ docList.length }}</span></h2>
      <el-input
          v-model="search"
          class="doc-search"
          placeholder="搜索文档…"
          prefix-icon="Search"
          clearable
      />
      <el-button text icon="Upload" @click="triggerUpload">上传</el-button>
      <el-button v-if="myDocs.length" text type="danger" icon="Delete" @click="clearDirtyData">全部清空</el-button>
      <input ref="fileInputRef" type="file" accept=".md,.markdown" class="file-input" @change="onFileSelected" />
    </header>

    <div class="library-body">
      <div class="card-grid" v-if="filteredList.length">
        <div class="doc-card" v-for="doc in filteredList" :key="doc.id">
          <div class="card-cover" @click="open(doc)">
            <el-icon :size="40"><Document /></el-icon>
          </div>
          <div class="card-info">
            <div class="info-top">
              <el-tooltip :content="doc.name" placement="top" :show-after="600">
                <div class="doc-name" @click="open(doc)">{{ doc.name }}</div>
              </el-tooltip>
              <el-dropdown trigger="click" @command="(cmd) => handleCardCommand(cmd, doc)">
                <el-icon class="more-btn"><MoreFilled /></el-icon>
                <template #dropdown>
                  <el-dropdown-menu>
                    <el-dropdown-item command="download" icon="Download">下载</el-dropdown-item>
                    <el-dropdown-item v-if="doc.mine" command="delete" icon="Delete" style="color: var(--danger)">删除文档</el-dropdown-item>
                  </el-dropdown-menu>
                </template>
              </el-dropdown>
            </div>
            <div class="doc-meta">
              <span>{{ doc.time }}</span>
              <el-tag v-if="doc.status === 'processing'" size="small" type="warning" round effect="light">导入中</el-tag>
              <el-tooltip v-else-if="doc.status === 'failed'" :content="doc.summary" placement="top">
                <el-tag size="small" type="danger" round effect="light">导入失败</el-tag>
              </el-tooltip>
              <el-tag v-else size="small" :type="doc.analyzed ? 'success' : 'info'" round effect="light">
                {{ doc.analyzed ? '已分析' : '待分析' }}
              </el-tag>
            </div>
          </div>
        </div>
      </div>

      <div v-else-if="!loading" class="doc-empty">
        <el-icon><Document /></el-icon>
        <span>{{ search ? '没有匹配的文档' : '还没有文档' }}</span>
        <button v-if="!search" type="button" @click="triggerUpload">上传第一篇文档</button>
      </div>
    </div>
  </div>
</template>

<script setup>
import { ref, computed, onMounted, onUnmounted } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { docApi } from '../../api/document'
import { downloadMarkdown } from '../../utils/download'
import { getUserId } from '../../utils/session'

const emit = defineEmits(['open'])

const loading = ref(false)
const docList = ref([])
const search = ref('')
const fileInputRef = ref(null)

const formatTime = (time) => new Date(time).toLocaleDateString()

// 列表里也有别人分享给我的文档；只有自己的文档能删
const toCard = (item) => ({
  id: item.id,
  name: item.title || '无标题',
  time: formatTime(item.createTime),
  analyzed: !!item.summary,
  // processing：上传的文件还在后台导入；failed：导入失败，原因在 summary 里
  status: item.status,
  summary: item.summary,
  mine: String(item.userId) === getUserId()
})

let refreshTimer = null

// silent：后台刷新导入进度时不显示加载遮罩
const fetchFiles = async (silent = false) => {
  clearTimeout(refreshTimer)
  if (!silent) loading.value = true
  try {
    const res = await docApi.getUserDocs(getUserId())
    if (res.data && Array.isArray(res.data)) {
      docList.value = res.data.map(toCard)
    }
  } catch (e) {
    console.error('拉取列表失败', e)
  } finally { loading.value = false }
  if (docList.value.some(d => d.status === 'processing')) {
    refreshTimer = setTimeout(() => fetchFiles(true), 2000)
  }
}

onMounted(fetchFiles)
onUnmounted(() => clearTimeout(refreshTimer))

// 列表已经全在手上，按标题边输边筛
const filteredList = computed(() => docList.value.filter(d => d.name.toLowerCase().includes(search.value.toLowerCase())))

const triggerUpload = () => fileInputRef.value?.click()

const onFileSelected = async (event) => {
  const rawFile = event.target.files[0]
  if (!rawFile) return

  loading.value = true
  try {
    await docApi.uploadDoc(rawFile)
    ElMessage.success(`“${rawFile.name}”已上传，正在导入`)
    await fetchFiles()
  } catch (e) {
    console.error('Upload failed', e)
    ElMessage.error('上传失败')
  } finally {
    event.target.value = ''
    loading.value = false
  }
}

const handleCardCommand = async (cmd, doc) => {
  if (cmd === 'delete') {
    ElMessageBox.confirm(`确定永久删除“${doc.name}”？`).then(async () => {
      loading.value = true
      try {
        await docApi.deleteDoc(doc.id)
        ElMessage.success('已删除')
        fetchFiles()
      } catch (e) { ElMessage.error('删除失败') }
      finally { loading.value = false }
    }).catch(() => {})
  } else if (cmd === 'download') {
    loading.value = true
    try {
      await downloadMarkdown(doc.id, doc.name)
      ElMessage.success('已下载')
    } catch (e) { ElMessage.error('获取最新内容失败') }
    finally { loading.value = false }
  }
}

const myDocs = computed(() => docList.value.filter(d => d.mine))

const clearDirtyData = () => {
  ElMessageBox.confirm(`将永久删除你的全部 ${myDocs.value.length} 篇文档，别人分享给你的文档会保留。是否继续？`, '清空全部文档', {
    confirmButtonText: '删除',
    cancelButtonText: '取消',
    type: 'warning'
  }).then(async () => {
    loading.value = true
    for (const doc of myDocs.value) {
      await docApi.deleteDoc(doc.id).catch(()=>{})
    }
    loading.value = false
    ElMessage.success('你的文档已清空')
    fetchFiles()
  }).catch(() => {})
}

const open = (doc) => {
  if (doc.status === 'processing') return ElMessage.info('还在导入，稍等一下')
  if (doc.status === 'failed') return ElMessage.error(doc.summary)
  emit('open', String(doc.id))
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
  display: flex;
  flex-shrink: 0;
  align-items: center;
  gap: 10px;
  height: 56px;
  padding: 0 24px;
  background: #fff;
  border-bottom: 1px solid var(--border);
}

.library-header h2 {
  display: flex;
  flex-shrink: 0;
  align-items: center;
  gap: 8px;
  margin: 0 auto 0 0;
  font-size: 15px;
  font-weight: 500;
  color: var(--text-primary);
}

/* 和编辑器工具栏一样，按钮无边框 */
.library-header .el-button.is-text {
  height: 32px;
  margin-left: 0;
  padding: 0 8px;
  border-radius: 8px;
  --el-button-hover-bg-color: var(--bg-hover);
  --el-button-active-bg-color: var(--bg-hover);
}

.library-header .el-button.is-text:not(.el-button--danger) {
  color: var(--text-secondary);
}

.doc-search {
  flex: 0 1 220px;
  min-width: 120px;
}

.file-input {
  display: none;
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

.library-body {
  flex: 1;
  min-height: 0;
  padding: 24px;
  overflow-y: auto;
}

.card-grid {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(200px, 1fr));
  gap: 16px;
}

.doc-card {
  overflow: hidden;
  background: #fff;
  border: 1px solid var(--border);
  border-radius: 12px;
  transition: box-shadow 0.18s ease, transform 0.18s ease;
}

.doc-card:hover {
  transform: translateY(-2px);
  box-shadow: 0 8px 24px rgba(20, 20, 19, 0.1);
}

.card-cover {
  display: flex;
  align-items: center;
  justify-content: center;
  height: 96px;
  color: var(--brand);
  cursor: pointer;
  background: var(--bg-sunken);
  border-bottom: 1px solid var(--border);
  transition: background 0.18s ease;
}

.doc-card:hover .card-cover {
  background: var(--ink-soft);
}

.card-info {
  padding: 12px 14px 14px;
}

.info-top {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
}

.doc-name {
  overflow: hidden;
  color: var(--text-primary);
  font-size: 13px;
  font-weight: 500;
  line-height: 20px;
  text-overflow: ellipsis;
  white-space: nowrap;
  cursor: pointer;
}

.more-btn {
  color: var(--text-muted);
  cursor: pointer;
}

.more-btn:hover {
  color: var(--text-primary);
}

.doc-meta {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-top: 10px;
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
  padding: 48px 12px;
  color: var(--text-muted);
  font-size: 12px;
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
</style>
