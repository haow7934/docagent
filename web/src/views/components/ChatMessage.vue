<template>
  <AgentSteps :steps="message.steps" collapsible />
  <MarkdownText v-if="message.text" :text="message.text" />

  <ApprovalPrompt
      v-if="message.approvals?.length"
      :approvals="message.approvals"
      @approve="approve(message)"
      @deny="deny(message)" />
  <div v-else-if="message.approvalOutcome" class="approval-outcome" :class="message.approvalOutcome">
    {{ message.approvalOutcome === 'approved' ? '你批准了这个操作' : '你拒绝了这个操作，它没有执行' }}
  </div>
  <QuestionPrompt
      v-if="message.question"
      :question="message.question"
      @answer="(text) => answer(message, text)" />

  <div v-if="message.actionResult" class="file-card" @click="openDocument(message.actionResult)">
    <el-icon size="24" color="var(--brand)"><Document /></el-icon>
    <div>
      <div class="file-name">{{ message.actionResult.title }}</div>
      <div class="file-desc">打开</div>
    </div>
  </div>
</template>

<script setup>
/**
 * Agent 的一条答复：执行的步骤、正文、等用户批准或回答的卡片、新建文档的卡片。
 * 对话页和全局助理抽屉都用它，外面的气泡和头像由各自的页面包。
 */
import { useAgentChat } from '../../composables/useAgentChat'
import { openDocument } from '../../utils/openDocument'
import AgentSteps from './AgentSteps.vue'
import MarkdownText from './MarkdownText.vue'
import ApprovalPrompt from './ApprovalPrompt.vue'
import QuestionPrompt from './QuestionPrompt.vue'

defineProps({ message: { type: Object, required: true } })

const { answer, approve, deny } = useAgentChat()
</script>

<style scoped>
.approval-outcome { font-size: 13px; line-height: 1.6; color: var(--text-muted); }
.approval-outcome.denied { color: var(--danger); }

.file-card {
  display: flex; align-items: center; gap: 12px; background: var(--bg-sunken); padding: 12px 16px;
  border-radius: 8px; cursor: pointer; transition: background 0.2s;
}
.file-card:hover { background: var(--bg-hover); }
.file-name { font-weight: 500; font-size: 14px; color: var(--text-primary); }
.file-desc { font-size: 12px; color: var(--text-muted); margin-top: 4px; }
</style>
