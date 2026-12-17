<template>
  <div class="prompt-card">
    <div class="prompt-card-head">
      <el-icon><QuestionFilled /></el-icon>
      <span class="head-title">{{ question.text }}</span>
    </div>

    <!-- 回答过的问题：卡片留着，显示用户的回答 -->
    <div v-if="question.answer != null" class="prompt-answer">
      <span class="answer-label">你的回答</span>
      <UserText class="answer-text" :content="question.answer" />
    </div>

    <div v-else-if="question.submitted" class="prompt-answer">已提交回答</div>
    <template v-else>
      <div v-if="question.options.length" class="prompt-card-options">
        <button
            v-for="(option, i) in question.options"
            :key="option"
            class="prompt-card-option"
            type="button"
            @click="emit('answer', option)"
        >
          <span class="option-index">{{ i + 1 }}.</span>
          <span>{{ option }}</span>
        </button>
      </div>

      <div class="prompt-input">
        <input
            ref="input"
            v-model="text"
            :placeholder="question.options.length ? '或输入其他回答' : '输入回答'"
            @keydown.enter.prevent="submit" />
        <button type="button" class="send-btn" :class="{ active: text.trim() }" title="发送（Enter）" @click="submit">
          <EnterIcon />
        </button>
      </div>
    </template>
  </div>
</template>

<script setup>
import { ref, onMounted } from 'vue'
import EnterIcon from './EnterIcon.vue'
import UserText from './UserText.vue'

/** question.answer 有值（哪怕是空串）就是回答过了 */
defineProps({
  question: { type: Object, required: true }
})

const emit = defineEmits(['answer'])

const input = ref(null)
const text = ref('')

const submit = () => {
  if (text.value.trim()) emit('answer', text.value.trim())
}

// 卡片出现时光标就在输入框里，直接打字回答
onMounted(() => input.value?.focus())
</script>

<style scoped>
.head-title {
  white-space: pre-wrap;
}

.prompt-card-option:hover {
  background: var(--ink-soft);
  color: var(--text-primary);
}

.prompt-answer {
  display: flex;
  align-items: baseline;
  gap: 10px;
  padding: 8px 10px;
  border-radius: 8px;
  background: var(--bg-sunken);
  font-size: 14px;
  line-height: 1.5;
}

.answer-label {
  flex: 0 0 auto;
  font-size: 12px;
  color: var(--text-muted);
}

.answer-text {
  min-width: 0;
  color: var(--text-primary);
  white-space: pre-wrap;
  word-break: break-word;
}

.prompt-input {
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 4px 4px 4px 12px;
  border: 1px solid var(--border);
  border-radius: 8px;
  transition: 0.15s ease;
}

.prompt-input:focus-within {
  border-color: var(--brand);
  box-shadow: 0 0 0 3px color-mix(in srgb, var(--brand) 14%, transparent);
}

.prompt-input input {
  flex: 1;
  min-width: 0;
  border: none;
  outline: none;
  background: transparent;
  font-size: 14px;
  line-height: 1.5;
  color: var(--text-primary);
}

.prompt-input input::placeholder {
  color: var(--text-muted);
}

/* 卡片里的输入框矮一些，发送键跟着小一号 */
.send-btn {
  width: 28px;
  height: 28px;
  border-radius: 7px;
  font-size: 16px;
}
</style>
