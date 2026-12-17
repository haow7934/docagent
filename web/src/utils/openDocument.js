import router from '../router'

/** Agent 新建的就是一篇正式文档，跟上传的一样在对话页右侧的面板里打开。 */
export function openDocument(card) {
  router.push({ path: '/dashboard', query: { doc: card.documentId } })
}
