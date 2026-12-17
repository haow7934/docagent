const assert = require('assert')

// 后端认 good（能改）和 viewer（只读）两个令牌；业务错误是 HTTP 200 加 code
const DOCS = {
  'Bearer good': { canEdit: true },
  'Bearer viewer': { canEdit: false }
}
global.fetch = async (url, options) => ({
  ok: true,
  status: 200,
  json: async () => DOCS[options.headers.Authorization]
    ? { code: 200, data: DOCS[options.headers.Authorization] }
    : { code: 600, message: '无权访问' }
})

const { server } = require('./index')

const authenticate = async (token) => {
  const connectionConfig = { readOnly: false, isAuthenticated: false }
  await server.configuration.onAuthenticate({ token, documentName: 'doc-1', connectionConfig })
  return connectionConfig
}

;(async () => {
  // 能改的用户：连接可写
  assert.strictEqual((await authenticate('good')).readOnly, false)

  // 只读协作者：连得上，但连接是只读的，它发来的改动不会被应用
  assert.strictEqual((await authenticate('viewer')).readOnly, true)

  // 读不到文档：拒绝连接
  await assert.rejects(authenticate('forged'), /unauthorized/)

  console.log('连接鉴权: 全部断言通过')
})().catch(error => {
  console.error(error)
  process.exit(1)
})
