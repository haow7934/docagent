/**
 * 当前这段对话，全应用一份。
 *
 * 对话页和其他页面的全局助理抽屉，是同一段对话的两个视图：
 * 会话 id、消息列表、"正在思考"都该是同一份。以前每处各存一份，只靠
 * localStorage 里的约定同步，谁忘了写谁就跑偏，同一个 bug 要修好几遍。
 */
import { ref } from 'vue'
import { agentApi } from '../api/agent'
import { STORAGE_KEYS } from '../constants'
import { toChatMessages } from '../utils/chatTurns'
import { approvalsOf, documentCardOf, questionOf } from '../utils/agentResult'

// 模块作用域：所有调用方拿到的是同一份
const sessionId = ref(localStorage.getItem(STORAGE_KEYS.GLOBAL_SESSION) || '')
const messages = ref([])
const isThinking = ref(false)
const historyLoading = ref(false)

/** 这一轮正在跑的步骤，run 结束后挪进那条消息里留档 */
const steps = ref([])

/**
 * 进度流里的一个事件。流是按任务开的，收到的都是这个任务自己的事件。
 *
 * 重连时服务端会从这次运行的开头补发，所以开始事件到来时清空步骤，按补发的事件重建。
 */
function onTaskEvent(type, data) {
  if (type === 'task_started' || type === 'task_continued') {
    // 只留下批准时带进来的那几步，其余按事件重建
    steps.value = steps.value.filter((s) => s.carried)
    return
  }
  if (type === 'model_delta') {
    // 接在同类的上一块后面。一轮里先推理、再正文、最后才是工具调用，
    // 所以中间来过工具调用，就是下一轮了，自然新开一块
    const last = steps.value[steps.value.length - 1]
    if (last && last.type === data.kind) {
      last.text += data.text
    } else {
      steps.value.push({ type: data.kind, text: data.text })
    }
  } else if (type === 'tool_call') {
    steps.value.push({
      type: 'tool',
      id: data.toolCallId,
      name: data.toolName,
      args: data.arguments,
      status: 'running',
      message: ''
    })
  } else if (type === 'step_tool') {
    const row = steps.value.find((s) => s.type === 'tool' && s.id === data?.toolCallId)
    if (row) {
      row.status = data.status
      row.message = data.message
    } else {
      steps.value.push({
        type: 'tool',
        id: data.toolCallId,
        name: data.toolName,
        args: '',
        status: data.status,
        message: data.message
      })
    }
  }
}

function beginRun() {
  steps.value = []
  isThinking.value = true
}

/** 步骤跟着那条答复走，下一轮开始时 steps 会清空，留在这儿才回得去看。 */
const takeSteps = () => steps.value.slice()

/** 原因明确、重发也没用的失败，直接说原因，不显示答复里写到一半的内容。 */
const FAILURES = {
  interrupted: '服务重启，任务被中断了，请重新发送指令。',
  queue_full: '现在排队的任务太多，请稍后重新发送。',
  model_auth_failed: '模型服务拒绝了 API Key：Key 无效、已过期，或没有这个模型的权限。',
  model_balance_insufficient: '模型服务账户余额不足。',
  model_request_rejected: '模型服务拒绝了这次请求。',
  repeated_tool_failure: '已停止：同一个工具调用用相同参数反复失败。'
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
function settleSteps() {
  for (const row of steps.value) {
    if (row.type === 'tool' && row.status === 'running') {
      row.status = 'unknown'
      row.message = row.message || '这一步没有返回结果'
    }
  }
}

function pushResult(result) {
  const approvals = approvalsOf(result)
  const question = questionOf(result)
  const failure = failureOf(result)

  for (const approval of approvals) {
    const row = steps.value.find(
        (s) => s.type === 'tool' && s.id === approval.toolCallId)
    if (row) row.status = 'waiting'
  }
  // 问题由问题卡片显示，这一步就不再以原始参数的形式出现在步骤里
  if (question) steps.value = steps.value.filter((s) => s.id !== question.toolCallId)
  settleSteps()

  const text = failure || (approvals.length ? '' : (result?.answer || (question ? '' : '（没有文字回复）')))
  // 最后一轮不带工具调用，它流式显示的正文就是答复，下面作为消息正文显示；
  // 留在步骤里就是同一段话显示两遍
  const last = steps.value[steps.value.length - 1]
  if (last?.type === 'text' && result?.answer && text === result.answer) steps.value.pop()

  messages.value.push({
    role: 'ai',
    text,
    taskId: result?.taskId,
    actionResult: documentCardOf(result),
    approvals,
    question,
    steps: takeSteps()
  })
}

/** 最后一条答复停在提问上时就是它：这时输入框里发的话是在回答问题，不是开新任务。 */
function messageAwaitingAnswer() {
  const last = messages.value[messages.value.length - 1]
  return last?.role === 'ai' && last.question ? last : null
}

/** 认下一个会话 id。服务端可能刚为这次请求建了会话，认下它，后面几轮才落在一起。 */
function useSession(id) {
  if (!id || id === sessionId.value) return
  sessionId.value = id
  localStorage.setItem(STORAGE_KEYS.GLOBAL_SESSION, id)
}

/** 开新对话。会话 id 必须一起清掉，否则下一条消息还是接着上一个会话。 */
function startNewSession() {
  sessionId.value = ''
  messages.value = []
  localStorage.removeItem(STORAGE_KEYS.GLOBAL_SESSION)
}

/** 换到另一个会话，并把它的历史铺上 */
async function openSession(id) {
  if (!id) return
  useSession(id)
  await loadHistory()
}

/**
 * 把这个会话已有的轮次拉回来铺上。
 *
 * 本地的 messages 只是缓存：换了会话不重载，看到的还是上一个会话的消息。
 */
async function loadHistory() {
  if (!sessionId.value) {
    messages.value = []
    return
  }
  historyLoading.value = true
  try {
    const res = await agentApi.getSessionHistory(sessionId.value)
    messages.value = toChatMessages(res.data)
  } catch (e) {
    console.error('Could not load chat history', e)
  } finally {
    historyLoading.value = false
  }
  // 不等它跑完：历史已经铺上了，接上的进度在后台继续推
  followRunningTask()
}

/**
 * 会话的最后一个任务还在跑（刷新了页面、换了设备），就接上它的进度流。
 *
 * 历史里这个任务跑到一半的那条答复先拿掉：接上后服务端会从这次运行的开头补发，
 * 步骤按补发的事件重建，跑完再像平常一样放上答复。
 */
async function followRunningTask() {
  const taskId = [...messages.value].reverse().find((m) => m.taskId)?.taskId
  if (!taskId || isThinking.value) return
  let task
  try {
    task = (await agentApi.getTaskHistory(taskId)).data
  } catch {
    return
  }
  if (task?.status !== 'running') return

  const last = messages.value[messages.value.length - 1]
  if (last?.role === 'ai' && last.taskId === taskId) messages.value.pop()
  await run(() => agentApi.followTask(taskId, onTaskEvent))
}

/**
 * 读一次运行的进度流到结束，把答复放进 messages。
 *
 * @returns 任务快照；失败返回 null
 */
async function run(stream, failurePrefix = '失败') {
  beginRun()
  try {
    const result = await stream()
    useSession(result?.sessionId)
    pushResult(result)
    return result
  } catch (e) {
    // 不编答案兜底。失败伪装成成功，比直接报错难查得多。
    console.error('Agent call failed', e)
    settleSteps()
    messages.value.push({
      role: 'ai',
      text: `${failurePrefix}：${e.message || '未知错误'}`,
      steps: takeSteps()
    })
    return null
  } finally {
    isThinking.value = false
  }
}

/**
 * 发一轮，把提问和答复都记进 messages。
 *
 * @returns 服务端响应，调用方要看 pending / taskId 时用；失败返回 null
 */
async function ask({ task, model, documentId, workspace } = {}) {
  if (!task || !task.trim() || isThinking.value) return null

  // 任务停在提问上时再开新任务，新任务也会卡在那个没回答的问题上
  const awaiting = messageAwaitingAnswer()
  if (awaiting) return answer(awaiting, task)

  messages.value.push({ role: 'user', text: task })
  return run(() => agentApi.startTask({
    task,
    model,
    // 不带就让服务端建一个。先建再发的话，发送失败会在列表里留下一个永远空着的会话。
    sessionId: sessionId.value || undefined,
    documentId: documentId || undefined,
    // all | current。current 时 Agent 只够得到挂着的这篇。
    workspace: workspace || 'all'
  }, onTaskEvent))
}

/** 回答这条答复停下来问的问题，让 run 接着跑。 */
async function answer(message, text) {
  const question = message?.question
  if (!question || !text || !text.trim() || isThinking.value) return null

  message.question = null
  messages.value.push({ role: 'user', text })
  return run(() => agentApi.continueTask(message.taskId,
      { userInputs: { [question.toolCallId]: text } }, onTaskEvent))
}

/** 允许这条答复停下来等的那批操作，让 run 接着跑。 */
async function approve(message) {
  const approvals = takeApprovals(message)
  if (!approvals.length) return null

  message.approvalOutcome = 'approved'
  message.steps = (message.steps || []).filter(
      (s) => !approvals.some((a) => a.toolCallId === s.id))

  return run(() => {
    // 批准的那几步在新的一轮里接着显示；它们的结果会以 step_tool 事件回来
    steps.value = approvals.map((a) => ({
      type: 'tool',
      id: a.toolCallId,
      name: a.toolName,
      args: JSON.stringify(a.params || {}),
      status: 'running',
      message: '',
      carried: true
    }))
    return agentApi.continueTask(message.taskId,
        { approvedToolCallIds: approvals.map((a) => a.toolCallId) }, onTaskEvent)
  }, '操作失败')
}

async function deny(message) {
  const approvals = takeApprovals(message)
  if (!approvals.length) return

  message.approvalOutcome = 'denied'
  for (const approval of approvals) {
    const row = (message.steps || []).find((s) => s.id === approval.toolCallId)
    if (row) {
      row.status = 'cancelled'
      row.message = '你拒绝了这个操作'
    }
  }

  try {
    await agentApi.cancelApproval(message.taskId)
  } catch (e) {
    console.error('Could not cancel', e)
  }
}

function takeApprovals(message) {
  const approvals = message?.approvals || []
  if (message) message.approvals = []
  return approvals
}

export function useAgentChat() {
  return {
    sessionId,
    messages,
    steps,
    isThinking,
    historyLoading,
    openSession,
    startNewSession,
    loadHistory,
    ask,
    answer,
    approve,
    deny
  }
}
