/**
 * 从 Agent 的响应里读出前端要用的东西。
 *
 * 这些字段名跟着后端 DTO 走，集中在这里，改的时候只有一个地方要动。
 */

/**
 * 任务到现在新建的所有文档，每篇在答复末尾显示一张卡片。
 *
 * 读的是 artifacts——任务产出什么记在那里，形状是 {kind:"documentId", ref, name}。
 */
export function createdDocumentsOf(result) {
  return (result?.artifacts || [])
      .filter(a => a?.kind === 'documentId')
      .map(a => ({ documentId: a.ref, title: a.name }))
}

/**
 * 一次工具调用新建的文档，没有新建就是 null。
 *
 * 用来从历史还原卡片：历史没有 artifacts，只有每次调用存下的 AgentToolResult；document_create
 * 的 data 里带着同样那两个字段。不还原的话，刷新一次页面文档就再也点不到了。
 */
export function createdDocumentOfToolResult(result) {
  const data = result?.data
  return data?.persisted ? { documentId: data.documentId, title: data.title } : null
}

/**
 * run 停下来等用户确认时，要确认的那批操作。
 *
 * 是个列表：一批工具调用可能同时停在好几个审批上，所以确认也是一次交一批。
 */
export function approvalsOf(result) {
  return (result?.pending || []).filter(p => p?.kind === 'APPROVAL' && p.toolCallId)
}

/**
 * run 停下来向用户提问时（ask_user），那个问题。
 *
 * 候选项在模型传给 ask_user 的参数里，是一个分号分隔的字符串。
 */
export function questionOf(result) {
  const pending = (result?.pending || []).find(p => p?.kind === 'ASK_USER' && p.toolCallId)
  return pending ? toQuestion(pending.toolCallId, pending.params) : null
}

/** 从 ask_user 的调用参数还原问题；历史里只有参数，没有 pending 条目。 */
export function toQuestion(toolCallId, params) {
  const options = String(params?.options || '')
    .split(/[;；]/)
    .map(o => o.trim())
    .filter(Boolean)
  return { toolCallId, text: params?.question || '', options }
}
