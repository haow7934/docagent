import test from 'node:test'
import assert from 'node:assert/strict'
import { splitQuote, withQuote } from './quote.js'

test('a message with a quote is taken apart the way it was put together', () => {
  const quote = { heading: '部署步骤', text: '第一段\n\n第二段' }

  assert.deepEqual(splitQuote(withQuote('改短一点\n不要超过一句', quote)), {
    message: '改短一点\n不要超过一句',
    quote
  })
})

test('a quote above the first heading has an empty heading', () => {
  const quote = { heading: '', text: '开头的一句' }

  assert.deepEqual(splitQuote(withQuote('这句什么意思', quote)), { message: '这句什么意思', quote })
})

test('a message without a quote stays as it is', () => {
  assert.deepEqual(splitQuote('总结这篇'), { message: '总结这篇', quote: null })
})
