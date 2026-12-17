<template>
  <div class="markdown-text" v-html="html"></div>
</template>

<script setup>
import { computed } from 'vue'
import { marked } from 'marked'
import DOMPurify from 'dompurify'

const props = defineProps({ text: { type: String, default: '' } })

// 模型回复是 Markdown；输出来自模型，可能夹带网页内容，渲染前要过一遍 DOMPurify
const html = computed(() => DOMPurify.sanitize(marked.parse(props.text, { breaks: true })))
</script>

<style scoped>
.markdown-text { word-break: break-word; text-align: left; line-height: 1.7; }
.markdown-text :deep(> :first-child) { margin-top: 0; }
.markdown-text :deep(> :last-child) { margin-bottom: 0; }
.markdown-text :deep(p) { margin: 0.5em 0; }
.markdown-text :deep(ul), .markdown-text :deep(ol) { margin: 0.5em 0; padding-left: 1.5em; }
.markdown-text :deep(h1), .markdown-text :deep(h2), .markdown-text :deep(h3),
.markdown-text :deep(h4) { margin: 0.8em 0 0.4em; font-size: 1.05em; font-weight: 600; }
.markdown-text :deep(code) { background: rgba(0, 0, 0, 0.06); padding: 0.1em 0.3em; border-radius: 4px; font-size: 0.9em; }
.markdown-text :deep(pre) { background: rgba(0, 0, 0, 0.05); padding: 0.75em; border-radius: 6px; overflow-x: auto; }
.markdown-text :deep(pre code) { background: none; padding: 0; }
.markdown-text :deep(blockquote) { margin: 0.5em 0; padding-left: 0.8em; border-left: 3px solid #ddd; color: #666; }
.markdown-text :deep(table) { border-collapse: collapse; margin: 0.5em 0; }
.markdown-text :deep(th), .markdown-text :deep(td) { border: 1px solid #ddd; padding: 0.3em 0.6em; }
.markdown-text :deep(a) { color: var(--brand); }
</style>
