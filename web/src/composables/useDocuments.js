/**
 * 当前用户能看到的文档，全应用一份：左侧文档栏、文档库、AI 助手读的是同一份。
 */
import { computed, ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { docApi } from '../api/document'
import { getUserId } from '../utils/session'

const docList = ref([])
const docsLoading = ref(false)

const docGroups = computed(() => [
  { name: '我的文档', emptyText: '还没有文档', docs: docList.value.filter(d => d.mine) },
  { name: '与我共享', emptyText: '他人共享的文档会显示在这里', docs: docList.value.filter(d => !d.mine) }
])

let refreshTimer = null

/** silent：后台刷新时不显示加载遮罩 */
export async function fetchDocs(silent = false) {
  clearTimeout(refreshTimer)
  if (!silent) docsLoading.value = true
  try {
    const res = await docApi.getUserDocs(getUserId())
    docList.value = res.data.map(item => ({
      id: item.id,
      name: item.title || '无标题',
      updateTime: item.updateTime,
      // processing：上传的文件还在后台导入；failed：导入失败，原因在 summary 里
      status: item.status,
      summary: item.summary,
      // 列表里也有别人共享给我的文档；只有自己的文档能删
      mine: String(item.userId) === getUserId()
    }))
    // 有文档还在导入，过一会儿再看
    if (docList.value.some(d => d.status === 'processing')) {
      refreshTimer = setTimeout(() => fetchDocs(true), 2000)
    }
  } catch (e) {
    console.error('Could not load documents', e)
  } finally {
    docsLoading.value = false
  }
}

/** 文档的标题。不在列表里就没有：已经删除、不再共享，或模型写错了 id */
export const documentTitle = (id) => docList.value.find(d => d.id === id)?.name

export function useDocuments() {
  const router = useRouter()

  /** 在编辑器里打开。还没导入好的打不开，说明原因 */
  function openDoc(doc) {
    if (doc.status === 'processing') return ElMessage.info('文档正在导入，请稍候')
    if (doc.status === 'failed') return ElMessage.error(doc.summary)
    router.push({ query: { doc: doc.id } })
  }

  return { docList, docGroups, docsLoading, fetchDocs, openDoc }
}
