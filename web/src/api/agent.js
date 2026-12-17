import request from '../utils/request'
import { streamTask } from './taskStream'

/**
 * 一次用户操作一个键。服务端拿它认出同一次提交：断线后客户端重发同一个请求，
 * 接上原来的运行，不会再跑一遍。所以重发要用同一个键，别在重连路径上重新生成。
 */
const submissionKey = () => `${Date.now()}-${Math.random().toString(36).slice(2)}`

export const agentApi = {
    // 开一个新任务，读它的进度流到结束，返回任务快照。onEvent 收每一步的事件
    startTask: (data, onEvent) => streamTask('/agent/tasks', {
        body: { ...data, idempotencyKey: submissionKey() },
        onEvent
    }),

    // 回答提问（userInputs，以被回答的那次调用的 toolCallId 为键）或批准操作
    // （approvedToolCallIds），让停下的任务接着跑
    continueTask: (taskId, { userInputs = {}, approvedToolCallIds = [] }, onEvent) =>
        streamTask(`/agent/tasks/${taskId}/continue`, {
            body: { userInputs, approvedToolCallIds, idempotencyKey: submissionKey() },
            onEvent
        }),

    // 接上一个还在跑的任务：刷新页面、换设备时用。从这次运行的开头补发
    followTask: (taskId, onEvent) =>
        streamTask(`/agent/tasks/${taskId}/events`, { onEvent }),

    // 查询任务状态和用量，执行步骤从进度流和会话历史获取
    getTaskHistory: (taskId) => request.get(`/agent/tasks/${taskId}`),

    // 拒绝本批待审批的工具调用
    cancelApproval: (taskId) => request.post(`/agent/tasks/${taskId}/approvals/cancel`),

    // 列出当前用户的会话，最近使用的在前
    listSessions: () => request.get('/agent/sessions'),

    // 一个会话的完整消息链
    getSessionHistory: (sessionId) =>
        request.get(`/agent/sessions/${sessionId}/history`),

    // 把会话改成关联这篇文档，documentId 为空是取消关联
    linkSession: (sessionId, documentId) =>
        request.put(`/agent/sessions/${sessionId}/document`, null, {
            params: { documentId: documentId || undefined }
        }),

    // 删除会话，连同消息历史
    deleteSession: (sessionId) => request.delete(`/agent/sessions/${sessionId}`)
}
