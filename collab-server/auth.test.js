const assert = require('assert')

// Spring 认 good（能改）和 viewer（只读）两个令牌；业务错误是 HTTP 200 加 code
const DOCS = {
  'Bearer good': { title: 't', canEdit: true },
  'Bearer viewer': { title: 't', canEdit: false }
}
global.fetch = async (url, options) => ({
  ok: true,
  status: 200,
  json: async () => DOCS[options.headers.Authorization]
    ? { code: 200, data: DOCS[options.headers.Authorization] }
    : { code: 600, message: '无权访问' }
})

const { server, syncToken } = require('./index')

const authenticate = (token) => {
  const connectionConfig = { readOnly: false, isAuthenticated: false }
  return server.configuration.onAuthenticate({ token, documentName: 'doc-1', connectionConfig })
    .then(context => ({ context, connectionConfig }))
}

;(async () => {
  // 能改的用户：连接可写，回存用它的令牌
  {
    const { context, connectionConfig } = await authenticate('good')
    assert.strictEqual(connectionConfig.readOnly, false)
    assert.strictEqual(context.token, 'good')
  }

  // 只读协作者：连得上，但连接是只读的，它发来的改动不会被应用
  {
    const { connectionConfig } = await authenticate('viewer')
    assert.strictEqual(connectionConfig.readOnly, true)
  }

  // 读不到文档：拒绝连接
  await assert.rejects(authenticate('forged'), /unauthorized/)

  // 前端刷新后发来的新令牌有效：换掉这条连接回存时用的令牌
  {
    const context = { token: 'expired' }
    await syncToken({ token: 'good', documentName: 'doc-1', context })
    assert.strictEqual(context.token, 'good')
  }

  // 新令牌无效：抛出（hocuspocus 会断开连接），原令牌不动
  {
    const context = { token: 'expired' }
    await assert.rejects(syncToken({ token: 'forged', documentName: 'doc-1', context }))
    assert.strictEqual(context.token, 'expired')
  }

  console.log('连接鉴权和令牌同步: 全部断言通过')
})().catch(error => {
  console.error(error)
  process.exit(1)
})
