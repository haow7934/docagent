/**
 * 编辑器里的页面：宽度固定，每行断在哪里和窗口、编辑区多宽无关。
 * 编辑区比页面窄时只露出一部分，横向滚动，或者调缩放比例看完整的一页。
 */
import { ref } from 'vue'

/** 100% 时的页面宽度：正文 760px，左右各留 20px */
export const PAGE_WIDTH = 800

/** 编辑区滚动条的粗细，编辑区要比页面宽出这么多才放得下一整页 */
export const SCROLLBAR_WIDTH = 8

/** 缩放比例，1 是 100%。全应用一份，换一篇文档不变 */
export const zoom = ref(1)
