<template>
  <div class="doc-editor">
    <div class="editor-toolbar" v-if="editor && editable">
      <el-tooltip content="加粗" placement="bottom">
        <button class="tb-btn" :class="{ active: isActive('bold') }" @click="editor.chain().focus().toggleBold().run()"><b>B</b></button>
      </el-tooltip>
      <el-tooltip content="斜体" placement="bottom">
        <button class="tb-btn" :class="{ active: isActive('italic') }" @click="editor.chain().focus().toggleItalic().run()"><i>I</i></button>
      </el-tooltip>
      <el-tooltip content="下划线" placement="bottom">
        <button class="tb-btn" :class="{ active: isActive('underline') }" @click="editor.chain().focus().toggleUnderline().run()"><u>U</u></button>
      </el-tooltip>
      <el-tooltip content="删除线" placement="bottom">
        <button class="tb-btn" :class="{ active: isActive('strike') }" @click="editor.chain().focus().toggleStrike().run()"><s>S</s></button>
      </el-tooltip>

      <span class="tb-divider"></span>

      <button v-for="level in [1, 2, 3]" :key="level" class="tb-btn"
              :class="{ active: isActive('heading', { level }) }"
              @click="editor.chain().focus().toggleHeading({ level }).run()">H{{ level }}</button>
      <button class="tb-btn" :class="{ active: isActive('paragraph') }"
              @click="editor.chain().focus().setParagraph().run()">正文</button>

      <span class="tb-divider"></span>

      <el-tooltip content="无序列表" placement="bottom">
        <button class="tb-btn" :class="{ active: isActive('bulletList') }" @click="editor.chain().focus().toggleBulletList().run()">
          <el-icon><List /></el-icon>
        </button>
      </el-tooltip>
      <el-tooltip content="有序列表" placement="bottom">
        <button class="tb-btn" :class="{ active: isActive('orderedList') }" @click="editor.chain().focus().toggleOrderedList().run()">
          <el-icon><Finished /></el-icon>
        </button>
      </el-tooltip>
      <el-tooltip content="引用" placement="bottom">
        <button class="tb-btn" :class="{ active: isActive('blockquote') }" @click="editor.chain().focus().toggleBlockquote().run()">
          <el-icon><ChatLineSquare /></el-icon>
        </button>
      </el-tooltip>

      <span class="tb-divider"></span>

      <el-tooltip v-for="align in alignOptions" :key="align.value" :content="align.label" placement="bottom">
        <button class="tb-btn" :class="{ active: isActive({ textAlign: align.value }) }"
                @click="editor.chain().focus().setTextAlign(align.value).run()">
          <el-icon><component :is="align.icon" /></el-icon>
        </button>
      </el-tooltip>

      <span class="tb-divider"></span>

      <el-tooltip content="插入图片" placement="bottom">
        <button class="tb-btn" :disabled="uploadingImage" @click="triggerImagePicker">
          <el-icon v-if="!uploadingImage"><Picture /></el-icon>
          <el-icon v-else class="is-loading"><Loading /></el-icon>
        </button>
      </el-tooltip>

      <span class="tb-divider"></span>

      <el-tooltip content="撤销" placement="bottom">
        <button class="tb-btn" :disabled="!canUndo" @click="editor.chain().focus().undo().run()">
          <el-icon><RefreshLeft /></el-icon>
        </button>
      </el-tooltip>
      <el-tooltip content="重做" placement="bottom">
        <button class="tb-btn" :disabled="!canRedo" @click="editor.chain().focus().redo().run()">
          <el-icon><RefreshRight /></el-icon>
        </button>
      </el-tooltip>
    </div>

    <!-- 放在滚动区里：跟着正文滚动，又不受页面缩放影响 -->
    <bubble-menu
        v-if="editor"
        :editor="editor"
        :should-show="canQuote"
        :append-to="() => scrollRef"
        :options="{ placement: 'top-start' }">
      <button class="quote-btn" @mousedown.prevent @click="quoteSelection">
        <el-icon><ChatDotRound /></el-icon>引用到对话
      </button>
    </bubble-menu>

    <div class="paper-scroll" ref="scrollRef">
      <editor-content :editor="editor" class="page" :style="{ width: PAGE_WIDTH + 'px', zoom }" />
    </div>

    <input ref="imageInputRef" type="file" accept="image/png,image/jpeg,image/gif,image/webp" multiple class="hidden-file-input" @change="handleImagePicked" />
  </div>
</template>

<script setup>
import { ref, computed } from 'vue'
import { useEditor, EditorContent } from '@tiptap/vue-3'
import { BubbleMenu } from '@tiptap/vue-3/menus'
import StarterKit from '@tiptap/starter-kit'
import Image from '@tiptap/extension-image'
import TextAlign from '@tiptap/extension-text-align'
import { TableKit } from '@tiptap/extension-table'
import { TaskList, TaskItem } from '@tiptap/extension-list'
import Collaboration from '@tiptap/extension-collaboration'
import CollaborationCaret from '@tiptap/extension-collaboration-caret'
import { ElMessage } from 'element-plus'
import { fileApi } from '../api/file'
import { PAGE_WIDTH, zoom } from './page'

const props = defineProps({
  /** 创建时定下：父组件每打开一篇文档都重建本组件 */
  editable: { type: Boolean, default: true },
  /** Hocuspocus provider，内容全部来自它的协同文档 */
  provider: { type: Object, required: true },
  /** 本人光标信息 { name, color } */
  user: { type: Object, required: true }
})
/** quote：把选中的文字引用到对话，{ heading, text }，heading 是所在小节的标题 */
const emit = defineEmits(['update', 'quote'])

const scrollRef = ref(null)
const imageInputRef = ref(null)
const uploadingImage = ref(false)

const alignOptions = [
  { value: 'left', label: '左对齐', icon: 'Fold' },
  { value: 'center', label: '居中', icon: 'Operation' },
  { value: 'right', label: '右对齐', icon: 'Expand' }
]

// useEditor 返回的是 shallowRef，编辑器内部事务不会触发组件重渲染，
// 工具栏的高亮/可用状态得靠这个计数器建立依赖。
const txVersion = ref(0)

const editor = useEditor({
  editable: props.editable,
  // 内容扩展必须与 collab/extensions.js 一致：协同服务用同一套扩展在协同状态和 Markdown 之间转换，
  // 这边多出的节点那边认不出，会在 Agent 读写时丢掉
  extensions: [
    // 关掉本地撤销栈，Collaboration 扩展提供协同感知的撤销
    StarterKit.configure({ undoRedo: false }),
    Image.configure({ inline: false, allowBase64: false }),
    TextAlign.configure({ types: ['heading', 'paragraph'] }),
    TableKit,
    TaskList,
    TaskItem.configure({ nested: true }),
    Collaboration.configure({ document: props.provider.document }),
    CollaborationCaret.configure({ provider: props.provider, user: props.user })
  ],
  // 正文排版样式挂在 .paper 上
  editorProps: {
    // 只读时默认不能获得焦点，加上 tabindex 才能判断用户是不是还在正文里选字
    attributes: { class: 'paper', tabindex: '0' },
    handlePaste: (view, event) => handleImageFiles(Array.from(event.clipboardData?.files || [])),
    handleDrop: (view, event) => handleImageFiles(Array.from(event.dataTransfer?.files || []))
  },
  onTransaction: () => {
    txVersion.value++
  },
  onUpdate: () => {
    emit('update')
  }
})

/** 工具栏高亮判断：读一次 txVersion 建立响应式依赖 */
const isActive = (...args) => {
  txVersion.value
  return editor.value?.isActive(...args) ?? false
}

const canUndo = computed(() => {
  txVersion.value
  return editor.value?.can().undo() ?? false
})

const canRedo = computed(() => {
  txVersion.value
  return editor.value?.can().redo() ?? false
})

/** 选中的文字，段落之间换行。选中的是几个单元格时，只有这几格的内容 */
const selectedText = (selection) => {
  const { content } = selection.content()
  return content.textBetween(0, content.size, '\n').trim()
}

// 焦点离开正文后，Agent 或别人的修改也会触发这个判断，不能让按钮再浮出来
const canQuote = ({ view, state }) => view.hasFocus() && selectedText(state.selection) !== ''

const quoteSelection = () => {
  const { doc, selection } = editor.value.state
  let heading = ''
  doc.nodesBetween(0, selection.from, (node) => {
    if (node.type.name === 'heading') heading = node.textContent
  })
  emit('quote', { heading, text: selectedText(selection) })
  // 取消选中，浮出的按钮跟着收起
  editor.value.commands.setTextSelection(selection.to)
}

const triggerImagePicker = () => imageInputRef.value?.click()

const handleImagePicked = (event) => {
  const files = Array.from(event.target.files)
  event.target.value = ''
  uploadImages(files)
}

/** 粘贴/拖拽进来的图片同样走上传，返回 true 表示已处理，阻止默认的 base64 内嵌 */
const handleImageFiles = (files) => {
  const images = files.filter(file => file.type.startsWith('image/'))
  if (images.length === 0) return false
  uploadImages(images)
  return true
}

/**
 * 图片本体传 MinIO，文档里只留下引用地址。
 * 不用 base64 内嵌：那样几 MB 的图片会被塞进协同文档并参与每次同步。
 * 多张图按顺序逐张上传、插入。
 */
const uploadImages = async (files) => {
  uploadingImage.value = true
  try {
    for (const file of files) {
      const res = await fileApi.upload(file)
      editor.value.chain().focus().setImage({
        src: `/api/files/preview/${res.data.fileId}`,
        alt: file.name
      }).run()
    }
    ElMessage.success(files.length > 1 ? `已插入 ${files.length} 张图片` : '已插入图片')
  } catch (e) {
    // 原因已由 request.js 弹出提示
    console.error('Image upload failed', e)
  } finally {
    uploadingImage.value = false
  }
}
</script>

<style scoped>
.doc-editor { display: flex; flex-direction: column; height: 100%; }

.editor-toolbar {
  display: flex;
  flex: none;
  flex-wrap: wrap;
  align-items: center;
  gap: 2px;
  padding: 8px 20px;
  background: var(--bg-raised);
  border-bottom: 1px solid var(--border);
  box-shadow: 0 1px 4px color-mix(in srgb, var(--text-primary) 4%, transparent);
}

.tb-btn {
  min-width: 32px;
  height: 30px;
  padding: 0 8px;
  border: none;
  border-radius: 5px;
  background: transparent;
  color: var(--text-secondary);
  font-size: 14px;
  cursor: pointer;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  transition: background 0.15s, color 0.15s;
}
.tb-btn:hover:not(:disabled) { background: var(--bg-sunken); }
.tb-btn.active { background: var(--ink-soft); color: var(--text-primary); }
.tb-btn:disabled { opacity: 0.4; cursor: not-allowed; }

.tb-divider { width: 1px; height: 18px; background: var(--border); margin: 0 6px; }

/* 连续页面：定宽，往下延伸，不分页。放得下就居中，放不下就横向滚动 */
.paper-scroll { position: relative; flex: 1; min-height: 0; overflow: auto; }

.quote-btn {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  height: 32px;
  padding: 0 12px;
  border: 1px solid var(--border);
  border-radius: 8px;
  background: var(--bg-raised);
  box-shadow: 0 4px 14px color-mix(in srgb, var(--text-primary) 12%, transparent);
  color: var(--text-primary);
  font-size: 13px;
  cursor: pointer;
}
.quote-btn:hover { background: var(--bg-sunken); }
.quote-btn .el-icon { color: var(--brand); }

.page { box-sizing: border-box; padding: 40px 20px 120px; margin: 0 auto; }

.hidden-file-input { display: none; }

/* ===== 正文排版 ===== */
:deep(.paper) {
  min-height: 60vh;
  outline: none;
  line-height: 1.8;
  font-size: 16px;
  color: var(--text-primary);
  word-break: break-word;
}
:deep(.paper > * + *) { margin-top: 0.75em; }
:deep(.paper h1) { font-size: 28px; font-weight: 500; line-height: 1.4; margin-top: 1.2em; }
:deep(.paper h2) { font-size: 22px; font-weight: 500; line-height: 1.4; margin-top: 1.1em; }
:deep(.paper h3) { font-size: 18px; font-weight: 500; line-height: 1.5; margin-top: 1em; }
:deep(.paper h4) { font-size: 16px; font-weight: 600; line-height: 1.5; margin-top: 1em; }
:deep(.paper h5) { font-size: 15px; font-weight: 600; line-height: 1.5; margin-top: 0.9em; }
:deep(.paper h6) { font-size: 14px; font-weight: 600; line-height: 1.5; margin-top: 0.9em; color: var(--text-secondary); }
:deep(.paper ul), :deep(.paper ol) { padding-left: 1.6em; }
:deep(.paper li) { margin: 0.2em 0; }
:deep(.paper li > p) { margin: 0; }

/* 任务列表：复选框在左，正文在右，完成项变灰划线 */
:deep(.paper ul[data-type="taskList"]) { list-style: none; padding-left: 0.2em; }
:deep(.paper ul[data-type="taskList"] li) { display: flex; align-items: flex-start; gap: 0.5em; }
:deep(.paper ul[data-type="taskList"] li > label) { flex: 0 0 auto; margin-top: 0.35em; user-select: none; }
:deep(.paper ul[data-type="taskList"] li > div) { flex: 1 1 auto; min-width: 0; }
:deep(.paper ul[data-type="taskList"] li[data-checked="true"] > div) {
  color: var(--text-secondary);
  text-decoration: line-through;
}

/* 表格：固定布局，内容多时在容器内横向滚动 */
:deep(.paper .tableWrapper) { overflow-x: auto; }
:deep(.paper table) { border-collapse: collapse; width: 100%; table-layout: fixed; }
:deep(.paper th), :deep(.paper td) {
  border: 1px solid var(--border);
  padding: 6px 10px;
  vertical-align: top;
  min-width: 3em;
}
:deep(.paper th) { background: var(--bg-sunken); font-weight: 600; text-align: left; }
:deep(.paper th > p), :deep(.paper td > p) { margin: 0; }
:deep(.paper .selectedCell) { background: var(--ink-soft); }
:deep(.paper blockquote) {
  border-left: 3px solid var(--border);
  padding-left: 14px;
  color: var(--text-secondary);
}
:deep(.paper img) {
  max-width: 100%;
  height: auto;
  border-radius: 4px;
  display: block;
}
:deep(.paper img.ProseMirror-selectednode) { outline: 2px solid var(--brand); }
:deep(.paper pre) {
  background: var(--bg-sunken);
  border-radius: 6px;
  padding: 12px 14px;
  font-size: 14px;
  line-height: 1.6;
  overflow-x: auto;
}
:deep(.paper code) {
  background: var(--bg-sunken);
  border-radius: 3px;
  padding: 1px 4px;
  font-size: 14px;
  font-family: ui-monospace, SFMono-Regular, Menlo, Consolas, monospace;
}
:deep(.paper pre code) { background: none; padding: 0; border-radius: 0; }
:deep(.paper a) { color: var(--brand); text-decoration: underline; }
:deep(.paper hr) { border: none; border-top: 1px solid var(--border); margin: 1.5em 0; }

/* ===== 远程协作光标（CollaborationCaret 只插 DOM 不带样式，必须自己写） ===== */
:deep(.collaboration-carets__caret) {
  border-left: 1px solid;      /* 颜色由扩展按用户色内联注入 */
  border-right: 1px solid;
  margin-left: -1px;
  margin-right: -1px;
  pointer-events: none;
  position: relative;
  word-break: normal;
}
:deep(.collaboration-carets__label) {
  position: absolute;          /* 关键：不脱离文档流就会铺满整行 */
  top: -1.4em;
  left: -1px;
  padding: 1px 6px;
  border-radius: 4px 4px 4px 0;
  color: var(--text-inverse);
  font-size: 12px;
  font-style: normal;
  font-weight: 500;
  line-height: normal;
  white-space: nowrap;
  user-select: none;
}
</style>
