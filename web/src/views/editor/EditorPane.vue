<template>
  <div class="editor-pane">
    <header class="toolbar">
      <div class="left">
        <slot name="leading" />
        <span class="doc-title">{{ docName }}</span>
        <el-tag v-if="ready && !canEdit" size="small" type="info">只读</el-tag>
        <span v-else class="save-status">{{ saveStatusText }}</span>
        <el-tooltip
            v-if="textStats"
            :content="`汉字 ${textStats.chineseCharacters} · 标点 ${textStats.punctuations} · 段落 ${textStats.lines}`"
            placement="bottom">
          <span class="doc-stats">{{ textStats.totalCharacters }} 字符</span>
        </el-tooltip>
      </div>

      <div class="header-right">
        <el-button text icon="Clock" title="版本历史" @click="openHistoryDrawer" />
        <el-button text icon="Download" title="下载" @click="handleDownload" />
        <CollaboratePanel
            :documentId="String(documentId)"
            :userId="currentUserId"
            @retry="connect" />
        <el-button v-if="canEdit" text type="primary" icon="Check" @click="handleManualSave" :loading="isSaving">保存</el-button>
      </div>
    </header>

    <main class="editor-main" v-loading="docLoading">
      <!-- 协同认证失败时没有 provider，编辑器不打开，错误和重试显示在工具栏上 -->
      <DocEditor
          v-if="ready && collabProvider"
          :editable="canEdit"
          :provider="collabProvider"
          :user="collabUser"
          @update="saveStatusText = '实时同步中'" />
    </main>

    <el-drawer v-model="showHistory" title="版本历史" size="350px" direction="rtl">
      <el-timeline v-if="versionList.length > 0">
        <el-timeline-item v-for="ver in versionList" :key="ver.id" :timestamp="new Date(ver.createTime).toLocaleString()" placement="top">
          <el-card shadow="hover" class="version-card">
            <p>版本 V{{ ver.versionNumber }}</p>
            <el-button v-if="canEdit" size="small" type="primary" plain style="margin-top:10px" @click="handleRestore(ver.versionNumber)">恢复</el-button>
          </el-card>
        </el-timeline-item>
      </el-timeline>
      <el-empty v-else description="暂无版本" />
    </el-drawer>

  </div>
</template>

<script setup>
import { ref, computed, watch, onMounted, onUnmounted } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { docApi } from '../../api/document'
import { downloadMarkdown } from '../../utils/download'
import { getUserId, getUserName } from '../../utils/session'
import CollaboratePanel from '../../collaboration/CollaboratePanel.vue'
import { useCollaboration } from '../../collaboration/useCollaboration'
import DocEditor from '../../editor/DocEditor.vue'

const props = defineProps({
  documentId: { type: [String, Number], required: true }
})

const {
  provider: collabProvider,
  collabUser,
  startCollaboration,
  stopCollaboration
} = useCollaboration()

const isSaving = ref(false)
const saveStatusText = ref('')
const docName = ref('未命名')
const currentUserName = getUserName()
const currentUserId = getUserId()
const docLoading = ref(false)
// 只读协作者看得到实时内容，但不能改：协同服务也把这条连接设成了只读
const canEdit = ref(false)
const ready = ref(false)
const showHistory = ref(false)
const versionList = ref([])
const textStats = ref(null)

const docId = computed(() => String(props.documentId))

function connect() {
  startCollaboration({
    documentId: docId.value,
    userId: currentUserId,
    userName: currentUserName
  })
}

async function load() {
  ready.value = false
  stopCollaboration()
  saveStatusText.value = ''
  textStats.value = null
  docLoading.value = true

  try {
    const { data } = await docApi.getDocDetail(docId.value)
    docName.value = data.title || '未命名'
    canEdit.value = data.canEdit
    saveStatusText.value = '已保存'

    docApi.getDocStats(docId.value)
        .then(res => { textStats.value = res.data })
        .catch(e => console.warn('Text stats request failed', e))

    connect()
    ready.value = true
  } catch (e) {
    console.error('Could not open the document', e)
    docName.value = '无法打开文档'
    ElMessage.error('无法打开文档')
  } finally {
    docLoading.value = false
  }
}

watch(docId, load)
onMounted(load)
onUnmounted(stopCollaboration)

const handleManualSave = async () => {
  isSaving.value = true
  saveStatusText.value = '保存中…'
  try {
    // 只带标题：分类不传就不改，传 'default' 会把 Agent 设的分类冲掉
    await docApi.updateDoc(docId.value, { title: docName.value })
    saveStatusText.value = '已保存'
    ElMessage.success('已保存')
  } catch (e) {
    saveStatusText.value = '保存失败'
    ElMessage.error('同步失败')
  } finally {
    isSaving.value = false
  }
}

const openHistoryDrawer = async () => {
  const res = await docApi.getVersions(docId.value)
  versionList.value = res.data
  showHistory.value = true
}

const handleRestore = async (verNum) => {
  ElMessageBox.confirm(`确定将文档恢复到 V${verNum}？未保存的修改将丢失。`, '恢复版本').then(async () => {
    try {
      await docApi.restoreVersion(docId.value, verNum)
      ElMessage.success('已恢复该版本')
      showHistory.value = false
      await load()
    } catch (e) {
      ElMessage.error('恢复失败')
    }
  }).catch(() => {})
}

const handleDownload = async () => {
  try {
    await downloadMarkdown(docId.value, docName.value)
    ElMessage.success('已导出')
  } catch (e) {
    ElMessage.error('导出失败')
  }
}

</script>

<style scoped>
.editor-pane {
  flex: 1; height: 100%; display: flex; flex-direction: column;
  background: #fff; min-width: 0;
  container-type: inline-size;
}
.toolbar { height: 56px; background: #fff; border-bottom: 1px solid var(--border); display: flex; align-items: center; padding: 0 16px; justify-content: space-between; gap: 16px; flex-shrink: 0; }
.toolbar .left { display: flex; align-items: center; gap: 10px; min-width: 0; }
.doc-title { min-width: 5em; font-size: 15px; font-weight: 500; color: var(--text-primary); overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.save-status,
.doc-stats { font-size: 12px; color: var(--text-muted); white-space: nowrap; }
.doc-stats { min-width: 0; overflow: hidden; text-overflow: ellipsis; cursor: default; }
/* 半屏时标题优先，同步状态先让位 */
@container (max-width: 640px) {
  .save-status { display: none; }
}
.header-right { display: flex; align-items: center; gap: 2px; flex-shrink: 0; }
/* 工具栏按钮一律无边框，和顶部横栏的图标一个样子；共享按钮和返回箭头也在这里面 */
.toolbar :deep(.el-button.is-text) {
  height: 32px; min-width: 32px; margin-left: 0; padding: 0 8px; border-radius: 8px;
  --el-button-hover-bg-color: var(--bg-hover);
  --el-button-active-bg-color: var(--bg-hover);
}
.toolbar :deep(.el-button.is-text:not(.el-button--primary)) { color: var(--text-secondary); }
.toolbar :deep(.el-button.is-text:not(.el-button--primary):hover) { color: var(--text-primary); }
.toolbar :deep(.el-button.is-text > .el-icon) { font-size: 16px; }
.editor-main { flex: 1; overflow-y: auto; position: relative; min-height: 0; }
</style>
