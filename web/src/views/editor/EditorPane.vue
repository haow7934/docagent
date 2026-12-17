<template>
  <div class="editor-pane" ref="paneRef">
    <header class="pane-header toolbar">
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
        <el-dropdown trigger="click" @command="setZoom">
          <el-button text title="缩放比例">{{ Math.round(zoom * 100) }}%</el-button>
          <template #dropdown>
            <el-dropdown-menu>
              <el-dropdown-item command="fit">适合宽度</el-dropdown-item>
              <el-dropdown-item v-for="value in [0.75, 0.9, 1, 1.25]" :key="value" :command="value">{{ value * 100 }}%</el-dropdown-item>
            </el-dropdown-menu>
          </template>
        </el-dropdown>
        <el-button text icon="Clock" title="版本历史" @click="openHistoryDrawer" />
        <el-button text icon="Download" title="下载" @click="handleDownload" />
        <CollaboratePanel :document-id="documentId" />
        <el-button v-if="canEdit" text type="primary" icon="Check" @click="handleManualSave" :loading="isSaving">保存</el-button>
        <slot name="trailing" />
      </div>
    </header>

    <main class="editor-main" v-loading="docLoading">
      <!-- 协同认证失败时没有 provider，编辑器不打开，错误和重试显示在工具栏上 -->
      <DocEditor
          v-if="ready && collabProvider"
          :editable="canEdit"
          :provider="collabProvider"
          :user="collabUser"
          @update="saveStatusText = '实时同步中'"
          @quote="emit('quote', $event)" />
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
import { ref, watch, onMounted, onUnmounted } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { docApi } from '../../api/document'
import { downloadMarkdown } from '../../utils/download'
import CollaboratePanel from '../../collaboration/CollaboratePanel.vue'
import { useCollaboration } from '../../collaboration/useCollaboration'
import DocEditor from '../../editor/DocEditor.vue'
import { PAGE_WIDTH, SCROLLBAR_WIDTH, zoom } from '../../editor/page'

const props = defineProps({
  documentId: { type: String, required: true }
})
const emit = defineEmits(['quote'])

const {
  provider: collabProvider,
  collabUser,
  readOnly,
  startCollaboration,
  stopCollaboration
} = useCollaboration()

const isSaving = ref(false)
const saveStatusText = ref('')
const docName = ref('未命名')
const docLoading = ref(false)
// 只读协作者看得到实时内容，但不能改：协同服务也把这条连接设成了只读
const canEdit = ref(false)
const ready = ref(false)
const showHistory = ref(false)
const versionList = ref([])
const textStats = ref(null)
const paneRef = ref(null)

// 「适合宽度」按编辑区现在的宽度算一次比例，正好露出完整的一页，最大放到 125%
const setZoom = (command) => {
  const fitZoom = (paneRef.value.clientWidth - SCROLLBAR_WIDTH) / PAGE_WIDTH
  zoom.value = command === 'fit' ? Math.min(Math.floor(fitZoom * 100) / 100, 1.25) : command
}

async function load() {
  ready.value = false
  stopCollaboration()
  saveStatusText.value = ''
  textStats.value = null
  docLoading.value = true

  try {
    const { data } = await docApi.getDocDetail(props.documentId)
    docName.value = data.title || '未命名'
    canEdit.value = data.canEdit
    saveStatusText.value = '已保存'

    docApi.getDocStats(props.documentId)
        .then(res => { textStats.value = res.data })
        .catch(e => console.warn('Text stats request failed', e))

    startCollaboration(props.documentId)
    ready.value = true
  } catch (e) {
    console.error('Could not open the document', e)
    docName.value = '无法打开文档'
    ElMessage.error('无法打开文档')
  } finally {
    docLoading.value = false
  }
}

watch(() => props.documentId, load)
// 打开之后权限被改了：编辑器能不能改是创建时定下的，按新权限重新打开
watch(readOnly, (value) => {
  const authenticated = value !== null
  if (authenticated && canEdit.value !== !value) load()
})
onMounted(load)
onUnmounted(stopCollaboration)

const handleManualSave = async () => {
  isSaving.value = true
  saveStatusText.value = '保存中…'
  try {
    // 只带标题：分类不传就不改，传 'default' 会把 Agent 设的分类冲掉
    await docApi.updateDoc(props.documentId, { title: docName.value })
    saveStatusText.value = '已保存'
    ElMessage.success('已保存')
  } catch (e) {
    saveStatusText.value = '保存失败'
    ElMessage.error('保存失败')
  } finally {
    isSaving.value = false
  }
}

const openHistoryDrawer = async () => {
  const res = await docApi.getVersions(props.documentId)
  versionList.value = res.data
  showHistory.value = true
}

const handleRestore = async (verNum) => {
  ElMessageBox.confirm(`确定将文档恢复到 V${verNum}？未保存的修改将丢失。`, '恢复版本').then(async () => {
    try {
      await docApi.restoreVersion(props.documentId, verNum)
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
    await downloadMarkdown(props.documentId, docName.value)
    ElMessage.success('已导出')
  } catch (e) {
    ElMessage.error('导出失败')
  }
}

</script>

<style scoped>
.editor-pane {
  flex: 1; height: 100%; display: flex; flex-direction: column;
  background: var(--bg-raised); min-width: 0;
  container-type: inline-size;
}
.toolbar { padding: 0 16px; justify-content: space-between; gap: 16px; }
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
.editor-main { flex: 1; position: relative; min-height: 0; }
</style>
