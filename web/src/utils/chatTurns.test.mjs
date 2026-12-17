import test from 'node:test'
import assert from 'node:assert/strict'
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

  assert.equal(reply.text, 'Spring AI 是……')
  assert.deepEqual(reply.steps.map((s) => [s.type, s.text || s.name]), [
    ['reasoning', '先搜一下'],
    ['text', '我查一下'],
    ['tool', 'web_search'],
    ['reasoning', '够了，可以回答']
  ])
  assert.equal(reply.steps[2].status, 'success')
})
