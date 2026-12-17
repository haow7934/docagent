<template>
  <el-dropdown trigger="click" placement="bottom-end" :show-arrow="false" popper-class="card-popper">
    <el-button text icon="MoreFilled" title="会话操作" @click.stop @keyup.enter.stop />
    <template #dropdown>
      <el-dropdown-menu>
        <el-dropdown-item v-if="documentId" icon="Link" @click="toggleLink">
          {{ linked ? '取消关联' : '关联当前文档' }}
        </el-dropdown-item>
        <el-dropdown-item icon="Delete" style="color: var(--danger)" @click="remove">删除会话</el-dropdown-item>
      </el-dropdown-menu>
    </template>
  </el-dropdown>
</template>

<script setup>
/** 历史会话里每一条的「更多」菜单：关联打开着的文档或取消关联、删除 */
import { computed } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { agentApi } from '../../api/agent'
import { useAgentChat } from '../../composables/useAgentChat'
import { useAgentSessions } from '../../composables/useAgentSessions'

const props = defineProps({
  session: { type: Object, required: true },
  /** 打开着的文档，停在文档库时为空，这时没有关联这一项 */
  documentId: { type: String, default: '' }
})

const { fetchSessions } = useAgentSessions()
const { sessionId, startNewSession } = useAgentChat()

const linked = computed(() => props.session.documentId === props.documentId)

// 请求失败的提示 request.js 已经弹过了
const toggleLink = async () => {
  if (linked.value) {
    await agentApi.linkSession(props.session.sessionId, '')
    ElMessage.success('已取消关联')
  } else {
    await agentApi.linkSession(props.session.sessionId, props.documentId)
    ElMessage.success('已关联')
  }
  fetchSessions()
}

const remove = async () => {
  // 点「取消」或关掉确认框时 confirm 会 reject，这时什么都不做
  const confirmed = await ElMessageBox.confirm('删除后该会话的记录将无法恢复，是否继续？', '删除会话', {
    confirmButtonText: '删除', cancelButtonText: '取消', type: 'warning'
  }).then(() => true, () => false)
  if (!confirmed) return

  await agentApi.deleteSession(props.session.sessionId)
  // 删的正好是正在看的会话，换成新会话，下一条消息才不会接着它
  if (sessionId.value === props.session.sessionId) startNewSession()
  ElMessage.success('已删除')
  fetchSessions()
}
</script>
