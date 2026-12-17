const assert = require('assert')

// 后端的内部接口：doc-busy 还在导入（500 加原因），doc-new 还没存过（404）
global.fetch = async (url) => url.endsWith('doc-busy')
  ? { ok: false, status: 500, text: async () => '文档正在导入，请稍后再试' }
  : { ok: false, status: 404 }

const { Document } = require('@hocuspocus/server')
const { server } = require('./index')

const load = async (documentName) => {
  const document = new Document(documentName)
  await server.configuration.onLoadDocument({ document, documentName })
  return document
}

;(async () => {
  // 读不到协同状态就不打开：当成空文档的话，下一次回存会把真实内容盖掉
  await assert.rejects(load('doc-busy'), /正在导入/)

  // 真的还没存过，从空文档开始
  assert.ok((await load('doc-new')).isEmpty('default'))

  console.log('加载协同状态: 全部断言通过')
  process.exit(0)  // Document 里的 Awareness 有定时器，进程不会自己退出
})().catch(error => {
  console.error(error)
  process.exit(1)
})
