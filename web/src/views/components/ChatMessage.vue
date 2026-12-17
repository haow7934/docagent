<template>
  <template v-for="(run, i) in message.runs" :key="i">
    <AgentSteps :steps="run.steps" collapsible />
    <MarkdownText v-if="run.text" :text="run.text" />

    <ApprovalPrompt
        v-if="run.approvals?.length"
        :approvals="run.approvals"
        @approve="approve(message)"
        @deny="deny(message)" />
    <div v-else-if="run.approvalOutcome" class="approval-outcome" :class="run.approvalOutcome">
      {{ run.approvalOutcome === 'approved' ? '已批准该操作' : '已拒绝该操作，未执行' }}
    </div>
    <QuestionPrompt
        v-if="run.question"
        :question="run.question"
        @answer="(text) => answer(message, text)" />
  </template>

  <!-- 还在跑：这次运行的步骤展开显示，接在前面几段后面 -->
  <div v-if="message === running" class="running">
    <AgentSteps :steps="steps" />
    <div class="running-line">
      <el-icon class="is-loading"><Loading /></el-icon> 处理中…
    </div>
  </div>

  <div v-for="doc in message.documents" :key="doc.documentId" class="file-card" @click="openDocument(doc)">
    <el-icon size="24" color="var(--brand)"><Document /></el-icon>
    <div>
      <div class="file-name">{{ doc.title }}</div>
      <div class="file-desc">打开</div>
    </div>
  </div>
</template>

<script setup>
/**
 * Agent 对一个任务的答复。任务每次跑到停下是一段，按顺序排：执行的步骤、正文、
 * 等用户批准或回答的卡片。还在跑时，后面显示这次运行的进度。最后是新建的文档，每篇一张卡片。
 * 前面的头像由 ChatPane 加。
 */
import { useRouter } from 'vue-router'
import { useAgentChat } from '../../composables/useAgentChat'
import AgentSteps from './AgentSteps.vue'
import MarkdownText from './MarkdownText.vue'
import ApprovalPrompt from './ApprovalPrompt.vue'
import QuestionPrompt from './QuestionPrompt.vue'

defineProps({ message: { type: Object, required: true } })

const router = useRouter()
const { steps, running, answer, approve, deny } = useAgentChat()

/** Agent 新建的就是一篇正式文档，和其他文档一样在编辑器里打开。 */
const openDocument = (doc) => router.push({ query: { doc: doc.documentId } })
</script>

<style scoped>
.running { display: flex; flex-direction: column; gap: 10px; color: var(--text-muted); font-style: italic; }
.running-line { display: flex; align-items: center; gap: 10px; }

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
