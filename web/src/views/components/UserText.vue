<template>
  <div>
    <div v-if="parts.quote" class="quote" :title="parts.quote.text">{{ parts.quote.text }}</div>
    <div>{{ parts.message }}</div>
  </div>
</template>

<script setup>
/** 用户发出的一段文字，带引用时引用显示在上面，最多三行 */
import { computed } from 'vue'
import { splitQuote } from '../../utils/quote'

const props = defineProps({
  content: { type: String, required: true }
})

const parts = computed(() => splitQuote(props.content))
</script>

<style scoped>
.quote {
  display: -webkit-box;
  overflow: hidden;
  margin-bottom: 6px;
  padding-left: 8px;
  border-left: 2px solid var(--border-strong);
  color: var(--text-secondary);
  font-size: 13px;
  -webkit-box-orient: vertical;
  -webkit-line-clamp: 3;
}
</style>
