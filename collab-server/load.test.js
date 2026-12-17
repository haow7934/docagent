const assert = require('assert')

// 读协同状态的接口：doc-busy 是业务错误（HTTP 200 加 JSON），doc-down 是 500，doc-new 还没存过（404）
global.fetch = async (url) => {
  if (url.includes('doc-busy')) {
    return {
      ok: true,
      status: 200,
      headers: new Map([['content-type', 'application/json']]),
      json: async () => ({ code: 600, message: '文档还在导入，稍后再打开' })
    }
  }
  return { ok: false, status: url.includes('doc-down') ? 500 : 404, headers: new Map() }
}

const { Document } = require('@hocuspocus/server')
const { server } = require('./index')

const load = (documentName) => server.configuration.onLoadDocument({
  document: new Document(documentName), documentName, context: { token: 't' }
})

;(async () => {
  // 读不到协同状态就不打开：当成空文档的话，下一次回存会把真实内容盖掉
  await assert.rejects(load('doc-busy'), /还在导入/)
  await assert.rejects(load('doc-down'), /500/)

  // 真的还没存过，从空文档开始
  const fresh = await load('doc-new')
  assert.ok(fresh.isEmpty('default'))

  console.log('加载协同状态: 全部断言通过')
  process.exit(0)  // Document 里的 Awareness 有定时器，进程不会自己退出
})().catch(error => {
  console.error(error)
  process.exit(1)
})
