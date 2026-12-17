/**
 * 后端经 /ai/* 读写文档时，协同服务什么时候回头调后端、保存失败怎么办。
 * 后端是假的，只记下收到的请求；协同服务是真的，监听在自己的端口上。
 */
const assert = require('assert')
const http = require('http')

const BACKEND_PORT = 18080
const COLLAB_PORT = 18234
process.env.SPRING_URL = `http://127.0.0.1:${BACKEND_PORT}`
process.env.COLLAB_PORT = String(COLLAB_PORT)
process.env.COLLAB_AI_SECRET = 'unit-test-secret'

const Y = require('yjs')
const { server, documentMarkdown, ydocFromMarkdown } = require('./index')

const backend = { state: Buffer.from(ydocFromMarkdown('第一段\n\n第二段')), saveStatus: 200, calls: [] }

const backendServer = http.createServer((req, res) => {
  let body = ''
  req.on('data', chunk => { body += chunk })
  req.on('end', () => {
    assert.strictEqual(req.headers['x-ai-secret'], 'unit-test-secret')
    assert.strictEqual(req.url, '/internal/collab/documents/doc-1')
    backend.calls.push(req.method)
    if (req.method === 'GET') return res.end(backend.state)

    if (backend.saveStatus === 200) {
      const saved = JSON.parse(body)
      backend.state = Buffer.from(saved.state, 'base64')
      // 两份内容是同一时刻的
      const doc = new Y.Doc()
      Y.applyUpdate(doc, backend.state)
      assert.strictEqual(documentMarkdown(doc), saved.markdown)
    }
    res.statusCode = backend.saveStatus
    res.end(backend.saveStatus === 500 ? '存储不可用' : '')
  })
})

const ai = async (path, body, secret = 'unit-test-secret') => {
  const res = await fetch(`http://127.0.0.1:${COLLAB_PORT}${path}`, {
    method: 'POST', headers: { 'X-AI-Secret': secret }, body: JSON.stringify({ documentId: 'doc-1', ...body })
  })
  return { status: res.status, ...(await res.json()) }
}
const read = async () => (await ai('/ai/read')).markdown
const replace = (old, replacement) => ai('/ai/replace', { old, new: replacement })

// 取出上一步到现在后端收到的请求。等一下再取：断开直连时也可能保存
const callsSinceLast = async () => {
  await new Promise(resolve => setTimeout(resolve, 200))
  return backend.calls.splice(0)
}

;(async () => {
  await new Promise(resolve => backendServer.listen(BACKEND_PORT, resolve))
  await server.listen()

  // 没有密钥一律拒绝
  assert.strictEqual((await ai('/ai/read', {}, 'wrong')).status, 403)
  assert.deepStrictEqual(await callsSinceLast(), [])

  // 读：只加载，不保存
  assert.strictEqual(await read(), '第一段\n\n第二段')
  assert.deepStrictEqual(await callsSinceLast(), ['GET'])

  // 改：加载一次、保存一次，之后不占内存
  assert.strictEqual((await replace('第一段', '第一段改')).ok, true)
  assert.deepStrictEqual(await callsSinceLast(), ['GET', 'PUT'])
  assert.strictEqual(server.hocuspocus.documents.size, 0)

  // 没有匹配上：没有改动，不保存
  assert.match((await replace('不存在', 'x')).error, /未找到/)
  assert.deepStrictEqual(await callsSinceLast(), ['GET'])

  // 保存失败：告诉调用方，改动留在内存里，读得到
  backend.saveStatus = 500
  assert.match((await replace('第二段', '第二段改')).error, /没有保存下来.*存储不可用/)
  assert.strictEqual(await read(), '第一段改\n\n第二段改')

  // 恢复之后再改，前一次没存下的一起存下
  backend.saveStatus = 200
  assert.strictEqual((await replace('第一段改', '第一段又改')).ok, true)
  await callsSinceLast()
  assert.strictEqual(server.hocuspocus.documents.size, 0)
  assert.strictEqual(await read(), '第一段又改\n\n第二段改')

  // 文档已经删除（404）：丢弃改动，不算失败，也不一直占着内存
  backend.saveStatus = 404
  assert.strictEqual((await replace('第二段改', '第二段')).ok, true)
  await callsSinceLast()
  assert.strictEqual(server.hocuspocus.documents.size, 0)

  console.log('读写和保存: 全部断言通过')
  process.exit(0)
})().catch(error => {
  console.error(error)
  process.exit(1)
})
