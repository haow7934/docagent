import { docApi } from '../api/document'

/** 下载文档存好的 Markdown 正文，文件名是 <标题>.md */
export async function downloadMarkdown(documentId, title) {
  const res = await docApi.getDocDetail(documentId)
  const url = URL.createObjectURL(new Blob([res.data.content || ''], { type: 'text/markdown;charset=utf-8' }))
  const link = document.createElement('a')
  link.href = url
  link.download = `${title}.md`
  link.click()
  URL.revokeObjectURL(url)
}
