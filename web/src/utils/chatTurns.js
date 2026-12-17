import { createdDocumentOfToolResult, toQuestion } from './agentResult.js'

/**
 * 把服务端的会话历史转成聊天气泡。
 *
 * 和当场看到的一样，一个任务一条答复，任务每次跑到停下是一段（见 useAgentChat）。
 * 历史里的工具调用和工具结果要折叠成实时那条路一样的 steps 挂在各段上，
 * 否则同一轮对话跑完是步骤卡、刷新一下变回裸 JSON。
 */
export function toChatMessages(entries) {
    const messages = []
    let steps = []
    let documents = []
    let lastTaskId = null

    // 攒到这里的是一段：接在这个任务的答复后面，任务的第一段新起一条答复
    const endRun = (taskId, text, question = null) => {
        let reply = messages[messages.length - 1]
        if (reply?.role !== 'ai' || reply.taskId !== taskId) {
            reply = { role: 'ai', taskId, runs: [], documents: [] }
            messages.push(reply)
        }
        reply.runs.push({ text, steps, question })
        reply.documents.push(...documents)
        steps = []
        documents = []
    }

    for (const e of entries || []) {
        if (e.taskId) lastTaskId = e.taskId
        if (e.role === 'user') {
            messages.push({ role: 'user', text: e.content, taskId: e.taskId })
            steps = []
            documents = []
            continue
        }

        if (e.role === 'assistant') {
            const calls = e.toolCalls || []
            // 推理在这一轮的正文和调用之前，和实时流过来的顺序一样
            if (e.reasoning && e.reasoning.trim()) steps.push({ type: 'reasoning', text: e.reasoning })
            // 不带工具调用的那一轮是终轮，它的文字就是答复
            if (!calls.length) {
                if (e.content) endRun(e.taskId, e.content)
                continue
            }
            if (e.content && e.content.trim()) steps.push({ type: 'text', text: e.content })
            for (const call of calls) {
                steps.push({
                    type: 'tool',
                    id: call.id,
                    name: call.name,
                    args: call.arguments,
                    status: 'running',
                    message: ''
                })
            }
            continue
        }

        if (e.role === 'tool') {
            const row = steps.find((s) => s.type === 'tool' && s.id === e.toolCallId)
            const result = parseResult(e.content)
            // 回答过的提问：任务在这里停过，这一段到问题为止，问题连同回答还原成卡片，
            // 接着跑的部分是同一条答复的下一段。任务被取消时这次调用记的是报错，照常作为一步显示
            if (row?.name === 'ask_user' && result?.status === 'success') {
                steps = steps.filter((s) => s !== row)
                endRun(e.taskId, '', { ...toQuestion(row.id, parseResult(row.args)), answer: result.data?.userInput ?? '' })
                continue
            }
            if (row && result) {
                row.status = result.status || 'success'
                row.message = result.message || ''
            }
            const created = createdDocumentOfToolResult(result)
            if (created) documents.push(created)
        }
    }

    // 跑到一半停下的轮次（等审批、等回答、失败、被取消）没有终轮答复，
    // 步骤不能跟着丢——那正是最需要看见发生过什么的时候。
    // 最后一次 ask_user 还没有回答，就是任务还停在这个问题上：还原成问题卡片。
    if (steps.length) {
        const asking = steps.find((s) => s.type === 'tool' && s.name === 'ask_user' && s.status === 'running')
        if (asking) steps = steps.filter((s) => s !== asking)
        endRun(lastTaskId, '', asking ? toQuestion(asking.id, parseResult(asking.args)) : null)
    }
    return messages
}

function parseResult(content) {
    try {
        return JSON.parse(content)
    } catch {
        return null
    }
}
