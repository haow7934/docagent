/**
 * 和 Agent 的会话，全应用一份，AI 助手和消息里的卡片读写的是同一份。
 *
 * 用户点「新会话」、选一个历史会话时换；打开、切换文档时，正在聊的关联了别的文档也换（见 enterDocument）。
 * 换走时没跑完的任务照常跑，再打开它就接着看进度。
 *
 * 一个会话是 { sessionId, messages, running, steps, usage, historyLoading }：
 * - messages 里一个任务一条答复（role 为 ai 的消息），答复由 runs 组成：任务每次开跑或接着跑到停下是一段，
 *   停下来提问或等审批，回答、批准后接着跑的部分接在同一条答复后面。
 *   每段是 { steps, text, question, approvals, approvalOutcome }。
 *   答复上的 documents 是这个任务新建的文档 [{ documentId, title }]；
 * - running 是正在跑的那条答复，处理中的进度显示在它里面，没在跑时是 null；
 * - steps 是这次运行正在跑的步骤，跑完挪进答复的那一段里留档；
 * - usage 是上下文的用量 { contextTokens, contextWindow }，还没有任务时是 null。contextTokens 是最近
 *   一次调模型时上下文的大小，运行中跟着变。
 */
import { computed, ref } from 'vue'
import { agentApi } from '../api/agent'
import { toChatMessages } from '../utils/chatTurns'
import { approvalsOf, createdDocumentsOf, questionOf } from '../utils/agentResult'
import { useAgentSessions } from './useAgentSessions'
import { fetchDocs } from './useDocuments'

const { sessionList, fetchSessions } = useAgentSessions()

/** sessionId 为空是还没发过消息的新会话，服务端收到第一条消息时才建会话 */
const createChat = (sessionId = '') => ({
  sessionId, messages: [], running: null, steps: [], usage: null, historyLoading: false
})

/** 正显示着的会话，AI 助手第一次显示时由 enterDocument 建好 */
const currentChat = ref(null)

/**
 * AI 助手显示出来、换文档时调用，决定显示哪个会话。
 * 正在聊的没有关联文档，或关联的就是这篇，接着聊；否则换成这篇最近的会话，没有就是新会话。
 * 还没发过消息的新会话里没有内容，也换。
 *
 * @param documentId 打开着的文档，停在文档库时为空串
 */
async function enterDocument(documentId) {
  if (!currentChat.value) return openLatestSession(documentId)

  const { sessionId } = currentChat.value
  const linkedTo = sessionList.value.find(s => s.sessionId === sessionId)?.documentId
  if (sessionId && (!linkedTo || linkedTo === documentId)) return

  const latest = documentId && sessionList.value.find(s => s.documentId === documentId)
  if (latest) {
    await openSession(latest.sessionId)
  } else {
    startNewSession()
  }
}

/** 打开页面时接着最近用过的会话，关联了别的文档的不算，一个都没有就是新会话。 */
async function openLatestSession(documentId) {
  startNewSession()
  const chat = currentChat.value
  chat.historyLoading = true
  await fetchSessions()
  chat.historyLoading = false
  const latest = sessionList.value.find(s => !s.documentId || s.documentId === documentId)
  if (!latest) return
  chat.sessionId = latest.sessionId
  await loadHistory(chat)
}

async function openSession(sessionId) {
  currentChat.value = createChat(sessionId)
  await loadHistory(currentChat.value)
}

function startNewSession() {
  currentChat.value = createChat()
}

/** 把会话已有的轮次拉回来铺上 */
async function loadHistory(chat) {
  chat.historyLoading = true
  try {
    const res = await agentApi.getSessionHistory(chat.sessionId)
    chat.messages = toChatMessages(res.data)
  } catch (e) {
    console.error('Could not load chat history', e)
  } finally {
    chat.historyLoading = false
  }
  // 不等它跑完：历史已经铺上了，接上的进度在后台继续推
  followLastTask(chat)
}

/** 刷新时恢复待处理的审批，或把当前运行的进度接在历史后面：运行中时，历史里不含这次运行，由进度流从头补发。 */
async function followLastTask(chat) {
  const taskId = [...chat.messages].reverse().find((m) => m.taskId)?.taskId
  if (!taskId) return
  let task
  try {
    task = (await agentApi.getTaskHistory(taskId)).data
  } catch {
    return
  }
  showUsage(chat, task)
  if (chat.running || (task.status !== 'running' && task.status !== 'action_required')) return
  const last = chat.messages.at(-1)
  const reply = last.role === 'ai' && last.taskId === taskId ? last : addReply(chat)
  reply.taskId = taskId
  const previous = lastRun(reply)
  if (task.status === 'action_required') {
    if (previous) previous.approvals = pendingApprovals(previous.steps, task)
    else reply.runs.push(finishRun(chat, task))
    return
  }

  const question = previous?.question
  if (question && question.answer == null) question.submitted = true
  await run(chat, reply, (onEvent) => {
    // 已批准的工具由续接流补发结果，保留原来的工具参数。
    if (previous) {
      chat.steps = previous.steps.filter(s => s.status === 'running').map(s => ({ ...s, carried: true }))
      previous.steps = previous.steps.filter(s => s.status !== 'running')
    }
    return agentApi.followTask(taskId, onEvent)
  })

  // 续接期间刷新时，历史里不含回答。等本段结束后只补回该问题的回答。
  if (question?.submitted) {
    const { data } = await agentApi.getSessionHistory(chat.sessionId)
    const answer = data.find(m => m.taskId === taskId && m.toolCallId === question.toolCallId)
    if (answer) question.answer = JSON.parse(answer.content).data.userInput
  }
}

/** 按任务的响应更新用量。一次模型都没调成的任务上下文大小是 0，留着之前的。 */
function showUsage(chat, { contextTokens, contextWindow }) {
  chat.usage = { contextTokens: contextTokens || chat.usage?.contextTokens, contextWindow }
}

/**
 * 进度流里的一个事件。流是按任务开的，收到的都是这个任务自己的事件。
 *
 * 重连时服务端会从这次运行的开头补发，所以开始事件到来时清空步骤，按补发的事件重建。
 */
function onTaskEvent(chat, type, data) {
  if (type === 'task_started' || type === 'task_continued') {
    // 只留下批准时带进来的那几步，其余按事件重建
    chat.steps = chat.steps.filter((s) => s.carried)
    // 新会话刚建好：认下它的 id，列表里也就有它了
    if (!chat.sessionId) {
      chat.sessionId = data.sessionId
      fetchSessions()
    }
    return
  }
  if (type === 'model_delta') {
    // 接在同类的上一块后面。一轮里先推理、再正文、最后才是工具调用，
    // 所以中间来过工具调用，就是下一轮了，自然新开一块
    const last = chat.steps[chat.steps.length - 1]
    if (last && last.type === data.kind) {
      last.text += data.text
    } else {
      chat.steps.push({ type: data.kind, text: data.text })
    }
  } else if (type === 'tool_call') {
    chat.steps.push({
      type: 'tool',
      id: data.toolCallId,
      name: data.toolName,
      args: data.arguments,
      status: 'running',
      message: ''
    })
  } else if (type === 'step_tool') {
    const row = chat.steps.find((s) => s.type === 'tool' && s.id === data?.toolCallId)
    if (row) {
      row.status = data.status
      row.message = data.message
    } else {
      chat.steps.push({
        type: 'tool',
        id: data.toolCallId,
        name: data.toolName,
        args: '',
        status: data.status,
        message: data.message
      })
    }
  } else if (type === 'context_usage') {
    chat.usage = { ...chat.usage, ...data }
  }
}

/** 步骤跟着答复的那一段走，下次运行开始时 steps 会清空，留在段里才回得去看。 */
const takeSteps = (chat) => chat.steps.slice()

/** 原因明确、重发也没用的失败，直接说原因，不显示答复里写到一半的内容。 */
const FAILURES = {
  interrupted: '服务已重启，任务已中断，请重新发送。',
  queue_full: '当前排队任务过多，请稍后重试。',
  model_auth_failed: '模型服务拒绝了 API Key：Key 无效、已过期，或无权使用该模型。',
  model_balance_insufficient: '模型服务账户余额不足。',
  model_request_rejected: '模型服务拒绝了本次请求。',
  repeated_tool_failure: '已停止：同一工具调用以相同参数多次失败。'
}

/** 进度流结束时任务只会是 success、action_required、cancelled、error 之一。 */
function failureOf(result) {
  if (result.status === 'cancelled') return '任务已取消。'
  if (result.status !== 'error') return ''
  return FAILURES[result.stoppedReason] || result.answer || `失败：${result.stoppedReason}`
}

/**
 * 每个跑完的调用都有自己的 step_tool，运行结束时还在转圈的就是没等到结果的
 * （运行失败、被取消）：标成未知，不能一直转。
 */
function settleSteps(chat) {
  for (const row of chat.steps) {
    if (row.type === 'tool' && row.status === 'running') {
      row.status = 'unknown'
      row.message = row.message || '该步骤未返回结果'
    }
  }
}

function pendingApprovals(steps, result) {
  const approvals = approvalsOf(result)
  for (const approval of approvals) {
    const row = steps.find(
        (s) => s.type === 'tool' && s.id === approval.toolCallId)
    if (row) row.status = 'waiting'
  }
  return approvals
}

/** 这次运行结束：收好步骤，返回它在答复里留下的一段。 */
function finishRun(chat, result) {
  const approvals = pendingApprovals(chat.steps, result)
  const question = questionOf(result)
  const failure = failureOf(result)

  // 问题由问题卡片显示，这一步就不再以原始参数的形式出现在步骤里
  if (question) chat.steps = chat.steps.filter((s) => s.id !== question.toolCallId)
  settleSteps(chat)

  const text = failure || (approvals.length ? '' : (result?.answer || (question ? '' : '（无文字回复）')))
  // 最后一轮不带工具调用，它流式显示的正文就是答复，作为这一段的正文显示；
  // 留在步骤里就是同一段话显示两遍
  const last = chat.steps[chat.steps.length - 1]
  if (last?.type === 'text' && result?.answer && text === result.answer) chat.steps.pop()

  return {
    text,
    approvals,
    question,
    steps: takeSteps(chat)
  }
}

/** 答复的最后一段。只有它可能停着等用户回答或批准。 */
const lastRun = (message) => message.runs[message.runs.length - 1]

/**
 * 在消息末尾加一条还没有内容的答复。
 * 返回的是从 messages 里读回的响应式那份，往它里面加段，界面才会更新。
 */
function addReply(chat) {
  chat.messages.push({ role: 'ai', taskId: null, runs: [], documents: [] })
  return chat.messages[chat.messages.length - 1]
}

/** 最后一条答复停在还没回答的提问上时就是它：这时输入框里发的话是在回答问题，不是开新任务。 */
function messageAwaitingAnswer(chat) {
  const last = chat.messages[chat.messages.length - 1]
  if (last?.role !== 'ai') return null
  const question = lastRun(last).question
  return question && question.answer == null ? last : null
}

/**
 * 读一次运行的进度流到结束，把这一段接在答复后面。
 *
 * 新任务的答复是刚加上的空的一条；回答、批准后接着跑的，是原来那条。
 * 只动传进来的会话：跑的过程中用户可能已经换到别的会话。
 */
async function run(chat, reply, stream, failurePrefix = '失败') {
  chat.steps = []
  chat.running = reply
  try {
    const result = await stream((type, data) => onTaskEvent(chat, type, data))
    // 新任务的 id 从结果里认下。会话 id 开始事件里就有，排队已满的任务没有开始过，也从这里认下
    chat.sessionId = result.sessionId
    reply.taskId = result.taskId
    showUsage(chat, result)
    reply.runs.push(finishRun(chat, result))
    reply.documents = createdDocumentsOf(result)
  } catch (e) {
    // 不编答案兜底。失败伪装成成功，比直接报错难查得多。
    console.error('Agent call failed', e)
    settleSteps(chat)
    reply.runs.push({ text: `${failurePrefix}：${e.message || '未知错误'}`, steps: takeSteps(chat) })
  } finally {
    chat.running = null
    // Agent 可能新建、删除了文档。删的是打开着的那篇时，拉到文档列表就会关掉它，
    // 所以先更新会话：文档没了，正在聊的会话也不再关联它，关掉文档时才不会被换走
    await fetchSessions()
    fetchDocs(true)
  }
}

/**
 * 发一轮，把提问和答复都记进 messages。
 * documentId 是正打开着的文档，没打开时为空串：「这篇」指的就是它，新会话也关联到它。
 */
async function ask({ task, model, documentId }) {
  const chat = currentChat.value
  if (!task || !task.trim() || chat.running) return

  // 任务停在提问上时再开新任务，新任务也会卡在那个没回答的问题上
  const awaiting = messageAwaitingAnswer(chat)
  if (awaiting) return answer(awaiting, task)

  chat.messages.push({ role: 'user', text: task })
  await run(chat, addReply(chat), (onEvent) => agentApi.startTask({
    task,
    model,
    documentId: documentId || undefined,
    // 不带就让服务端建一个。先建再发的话，发送失败会在列表里留下一个永远空着的会话。
    sessionId: chat.sessionId || undefined
  }, onEvent))
}

/**
 * 回答这条答复停下来问的问题，让任务接着跑。
 *
 * 回答是 ask_user 这次调用的结果，不是一条新的用户消息：记在提问卡片上，不另起对话气泡，
 * 接着跑的部分接在同一条答复后面，和刷新后从历史还原出来的一样。
 */
async function answer(message, text) {
  const chat = currentChat.value
  const last = lastRun(message)
  const question = last.question
  if (!question || question.answer != null || !text || !text.trim() || chat.running) return

  last.question = { ...question, answer: text }
  await run(chat, message, (onEvent) => agentApi.continueTask(message.taskId,
      { userInputs: { [question.toolCallId]: text } }, onEvent))
}

/** 允许这条答复停下来等的那批操作，让任务接着跑。 */
async function approve(message) {
  const chat = currentChat.value
  const approvals = takeApprovals(message)
  if (!approvals.length) return

  const last = lastRun(message)
  last.approvalOutcome = 'approved'
  last.steps = last.steps.filter((s) => !approvals.some((a) => a.toolCallId === s.id))

  await run(chat, message, (onEvent) => {
    // 批准的那几步挪到接着跑的这一段里显示；它们的结果会以 step_tool 事件回来
    chat.steps = approvals.map((a) => ({
      type: 'tool',
      id: a.toolCallId,
      name: a.toolName,
      args: JSON.stringify(a.params || {}),
      status: 'running',
      message: '',
      carried: true
    }))
    return agentApi.continueTask(message.taskId,
        { approvedToolCallIds: approvals.map((a) => a.toolCallId) }, onEvent)
  }, '操作失败')
}

async function deny(message) {
  const approvals = takeApprovals(message)
  if (!approvals.length) return

  const last = lastRun(message)
  last.approvalOutcome = 'denied'
  for (const approval of approvals) {
    const row = last.steps.find((s) => s.id === approval.toolCallId)
    if (row) {
      row.status = 'cancelled'
      row.message = '已拒绝该操作'
    }
  }

  try {
    await agentApi.cancelApproval(message.taskId)
  } catch (e) {
    console.error('Could not cancel', e)
  }
}

/** 取走答复最后一段等批准的那批操作：审批卡片随之收起，同一批不会交两次。 */
function takeApprovals(message) {
  const last = lastRun(message)
  const approvals = last.approvals || []
  last.approvals = []
  return approvals
}

export function useAgentChat() {
  return {
    sessionId: computed(() => currentChat.value.sessionId),
    messages: computed(() => currentChat.value.messages),
    steps: computed(() => currentChat.value.steps),
    running: computed(() => currentChat.value.running),
    isThinking: computed(() => currentChat.value.running !== null),
    usage: computed(() => currentChat.value.usage),
    historyLoading: computed(() => currentChat.value.historyLoading),
    enterDocument,
    openSession,
    startNewSession,
    ask,
    answer,
    approve,
    deny
  }
}
