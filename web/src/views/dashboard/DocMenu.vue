<template>
  <el-dropdown trigger="click" @command="handleCommand">
    <button class="doc-menu-btn" type="button" aria-label="文档操作" @click.stop>
      <el-icon><MoreFilled /></el-icon>
    </button>
    <template #dropdown>
      <el-dropdown-menu>
        <el-dropdown-item command="download" icon="Download">下载</el-dropdown-item>
        <el-dropdown-item v-if="doc.mine" command="delete" icon="Delete" style="color: var(--danger)">删除文档</el-dropdown-item>
      </el-dropdown-menu>
    </template>
  </el-dropdown>
</template>

<script setup>
/** 一篇文档的「更多」菜单，左侧文档栏和文档库的卡片共用 */
import { useRoute, useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { docApi } from '../../api/document'
import { useDocuments } from '../../composables/useDocuments'
import { downloadMarkdown } from '../../utils/download'

const props = defineProps({
  doc: { type: Object, required: true }
})

const route = useRoute()
const router = useRouter()
const { fetchDocs } = useDocuments()

const handleCommand = (command) => (command === 'delete' ? remove() : download())

// 请求失败的提示 request.js 已经弹过了
const download = () => downloadMarkdown(props.doc.id, props.doc.name)

const remove = async () => {
  // 点「取消」或关掉确认框时 confirm 会 reject，这时什么都不做
  const confirmed = await ElMessageBox.confirm(`确定永久删除“${props.doc.name}”？`, '删除文档', {
    confirmButtonText: '删除', cancelButtonText: '取消', type: 'warning'
  }).then(() => true, () => false)
  if (!confirmed) return

  // 正开着这篇就先回文档库，编辑器断开协同之后再删
  if (route.query.doc === props.doc.id) await router.push({ query: {} })
  await docApi.deleteDoc(props.doc.id)
  ElMessage.success('已删除')
  fetchDocs()
}
</script>

<style scoped>
.doc-menu-btn {
  display: flex;
  flex: none;
  align-items: center;
  justify-content: center;
  width: 24px;
  height: 24px;
  padding: 0;
  color: var(--text-muted);
  background: transparent;
  border: 0;
  border-radius: 6px;
  cursor: pointer;
}

.doc-menu-btn:hover {
  color: var(--text-primary);
  background: var(--bg-hover);
}
</style>
