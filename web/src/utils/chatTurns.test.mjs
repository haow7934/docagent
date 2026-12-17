import test from 'node:test'
import assert from 'node:assert/strict'
import { createdDocumentsOf } from './agentResult.js'
import { toChatMessages } from './chatTurns.js'

// 刷新后按历史重建的步骤，要和实时流过来时看到的一样：每轮先推理，再正文和调用；
// 最后一轮的正文是答复本身，不在步骤里
test('history shows each round\'s reasoning ahead of what the round said and did', () => {
  const [, reply] = toChatMessages([
    { role: 'user', taskId: 'task-1', content: '查一下资料' },
    {
      role: 'assistant',
      taskId: 'task-1',
      reasoning: '先搜一下',
      content: '我查一下',
      toolCalls: [{ id: 'call-1', name: 'web_search', arguments: '{"query":"Spring AI"}' }]
    },
    { role: 'tool', taskId: 'task-1', toolCallId: 'call-1', content: '{"status":"success","message":"ok"}' },
    { role: 'assistant', taskId: 'task-1', reasoning: '够了，可以回答', content: 'Spring AI 是……' }
  ])
  const [run] = reply.runs

  assert.equal(run.text, 'Spring AI 是……')
  assert.deepEqual(run.steps.map((s) => [s.type, s.text || s.name]), [
    ['reasoning', '先搜一下'],
    ['text', '我查一下'],
    ['tool', 'web_search'],
    ['reasoning', '够了，可以回答']
  ])
  assert.equal(run.steps[2].status, 'success')
})

// 一个任务建了几篇，答复末尾就有几张卡片，中途停下来提问也不丢、不重复；刷新前后一样
test('a reply lists every document its task created, live and from history', () => {
  const created = (toolCallId, documentId, title) => ({
    role: 'tool',
    taskId: 'task-1',
    toolCallId,
    content: JSON.stringify({ status: 'success', data: { documentId, title, persisted: true } })
  })
  const calls = (...toolCalls) => ({ role: 'assistant', taskId: 'task-1', content: '', toolCalls })
  const createCall = (id) => ({ id, name: 'document_create', arguments: '{}' })

  const [, reply, ...rest] = toChatMessages([
    { role: 'user', taskId: 'task-1', content: '写三篇' },
    calls(createCall('call-1'), createCall('call-2')),
    created('call-1', 'doc-1', '第一篇'),
    created('call-2', 'doc-2', '第二篇'),
    calls({ id: 'call-ask', name: 'ask_user', arguments: '{"question":"第三篇写什么？"}' }),
    { role: 'tool', taskId: 'task-1', toolCallId: 'call-ask', content: '{"status":"success","data":{"userInput":"随便"}}' },
    calls(createCall('call-3')),
    created('call-3', 'doc-3', '第三篇'),
    { role: 'assistant', taskId: 'task-1', content: '写好了' }
  ])

  assert.equal(rest.length, 0)
  assert.equal(reply.runs.length, 2)
  assert.deepEqual(reply.documents, [
    { documentId: 'doc-1', title: '第一篇' },
    { documentId: 'doc-2', title: '第二篇' },
    { documentId: 'doc-3', title: '第三篇' }
  ])
  assert.deepEqual(createdDocumentsOf({
    artifacts: reply.documents.map((d) => ({ kind: 'documentId', ref: d.documentId, name: d.title }))
  }), reply.documents)
})
