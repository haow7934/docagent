<template>
  <div class="collaborate-bar">
    <div class="bar-error" v-if="connectionError">
      <el-icon><WarningFilled /></el-icon>
      <span>{{ connectionError }}</span>
      <button class="retry-btn" type="button" @click="startCollaboration(documentId)">重试</button>
    </div>

    <el-popover trigger="click" placement="bottom-end" :width="340" @show="loadCollaborators">
      <template #reference>
        <el-button text icon="Share" title="共享" />
      </template>

      <template v-if="isOwner">
        <p class="share-hint">共享的文档会出现在对方的文档列表里，文件仍保存在所有者的存储中。</p>
        <div class="share-form">
          <el-input
            v-model="collaboratorQuery"
            size="small"
            clearable
            placeholder="用户名或 ID"
            @keyup.enter="handleGrant"
          />
          <!-- 下拉不挂到 body 上：挂出去的话点选项算点在弹窗外面，弹窗会关掉 -->
          <el-select v-model="collaboratorRole" size="small" :teleported="false" style="width: 84px; flex: none;">
            <el-option label="可编辑" value="editor" />
            <el-option label="只读" value="viewer" />
          </el-select>
          <el-button type="primary" size="small" :loading="granting" @click="handleGrant">
            共享
          </el-button>
        </div>
      </template>

      <ul class="member-list" v-loading="loading">
        <li v-for="member in collaborators" :key="member.userId" class="member">
          <span class="member-avatar">{{ member.username.charAt(0) }}</span>
          <span class="member-name">
            {{ member.username }}<span v-if="String(member.userId) === userId" class="member-me">（你）</span>
          </span>
          <template v-if="isOwner && member.role !== 'owner'">
            <el-select
                :model-value="member.role"
                size="small"
                class="role-select"
                :teleported="false"
                @change="(role) => changeRole(member, role)">
              <el-option label="可编辑" value="editor" />
              <el-option label="只读" value="viewer" />
            </el-select>
            <el-button text icon="Close" title="取消共享" class="remove-btn" @click="revoke(member)" />
          </template>
          <span v-else class="member-role">{{ ROLE_LABELS[member.role] }}</span>
        </li>
      </ul>
    </el-popover>
  </div>
</template>

<script setup>
import { ref, computed } from 'vue'
import { ElMessage } from 'element-plus'
import { docApi } from '../api/document'
import { userApi } from '../api/user'
import { getUserId } from '../utils/session'
import { useCollaboration } from './useCollaboration'

const props = defineProps({
  documentId: { type: String, required: true }
})

const userId = getUserId()
const { connectionError, startCollaboration } = useCollaboration()

const ROLE_LABELS = { owner: '所有者', editor: '可编辑', viewer: '只读' }

const collaboratorQuery = ref('')
const collaboratorRole = ref('editor')
const granting = ref(false)
const collaborators = ref([])
const loading = ref(false)

// 只有所有者能共享、改权限、移除；其他人只看名单
const isOwner = computed(() => collaborators.value.some(
    (m) => m.role === 'owner' && String(m.userId) === userId))

// 每次打开弹窗都重新拉：别人可能刚改过
async function loadCollaborators() {
  loading.value = true
  try {
    collaborators.value = (await docApi.getCollaborators(props.documentId)).data
  } finally {
    loading.value = false
  }
}

async function handleGrant() {
  const query = collaboratorQuery.value.trim()
  if (!query) {
    ElMessage.warning('请输入用户名或用户 ID')
    return
  }

  granting.value = true
  try {
    let collaboratorUserId = query
    if (!/^\d+$/.test(query)) {
      const userRes = await userApi.getUserByUsername(query)
      collaboratorUserId = userRes?.data?.id
    }

    if (!collaboratorUserId) {
      ElMessage.error('用户不存在')
      return
    }
    if (String(collaboratorUserId) === userId) {
      ElMessage.warning('不能把文档共享给自己')
      return
    }

    await docApi.grantCollaborator(props.documentId, collaboratorUserId, collaboratorRole.value)
    ElMessage.success('已共享')
    collaboratorQuery.value = ''
    await loadCollaborators()
  } catch (e) {
    ElMessage.error(e?.message || '共享失败')
  } finally {
    granting.value = false
  }
}

// 失败的提示 request.js 已经弹过了，这里只管刷新名单
async function changeRole(member, role) {
  await docApi.grantCollaborator(props.documentId, member.userId, role).catch(() => {})
  await loadCollaborators()
}

async function revoke(member) {
  await docApi.revokeCollaborator(props.documentId, member.userId).catch(() => {})
  await loadCollaborators()
}
</script>

<style scoped>
.collaborate-bar {
  display: flex;
  align-items: center;
  gap: 8px;
}

.bar-error {
  display: flex;
  align-items: center;
  gap: 6px;
  padding: 2px 8px;
  font-size: 13px;
  color: var(--danger);
  white-space: nowrap;
  background: var(--danger-soft);
  border-radius: 4px;
}

.share-hint {
  margin: 0 0 10px;
  font-size: 12px;
  line-height: 1.6;
  color: var(--text-muted);
}

.share-form {
  display: flex;
  align-items: center;
  gap: 6px;
  padding-bottom: 12px;
  margin-bottom: 8px;
  border-bottom: 1px solid var(--border);
}

.share-form .el-button {
  margin-left: 0;
}

.member-list {
  min-height: 40px;
  margin: 0;
  padding: 0;
  list-style: none;
}

.member {
  display: flex;
  align-items: center;
  gap: 10px;
  min-height: 40px;
}

.member-avatar {
  display: flex;
  flex: none;
  align-items: center;
  justify-content: center;
  width: 26px;
  height: 26px;
  color: var(--text-secondary);
  font-size: 12px;
  background: var(--ink-soft);
  border-radius: 50%;
}

.member-name {
  flex: 1;
  min-width: 0;
  overflow: hidden;
  color: var(--text-primary);
  font-size: 13px;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.member-me {
  color: var(--text-muted);
}

.member-role {
  flex: none;
  color: var(--text-muted);
  font-size: 12px;
}

/* 名单里的权限下拉和移除按钮无边框，和工具栏一个样子 */
.role-select {
  flex: none;
  width: 84px;
}

.role-select :deep(.el-select__wrapper) {
  background: transparent;
  box-shadow: none;
}

.role-select :deep(.el-select__wrapper:hover),
.role-select :deep(.el-select__wrapper.is-focused) {
  background: var(--bg-hover);
}

.remove-btn.el-button.is-text {
  width: 28px;
  height: 28px;
  margin-left: 0;
  padding: 0;
  color: var(--text-muted);
  border-radius: 8px;
  --el-button-hover-bg-color: var(--bg-hover);
}

.remove-btn.el-button.is-text:hover {
  color: var(--danger);
}

.retry-btn {
  border: none;
  background: transparent;
  color: var(--danger);
  font-size: 13px;
  font-weight: 500;
  cursor: pointer;
  padding: 0 2px;
}
</style>
