/**
 * DocAgent 协同同步服务（Hocuspocus）。
 *
 * 只管多人编辑的合并、广播和 Markdown 转换，权限和存储都归后端：
 * - 浏览器的编辑器连上来时，问后端一次这个用户能不能看、能不能改；
 * - Agent 的读写由后端调 /ai/*，权限后端已经查过，这里只认密钥；
 * - 文档第一次打开时向后端要协同状态，有改动时交给后端存。
 *
 * 环境变量：
 *   COLLAB_PORT       监听端口，默认 1234
 *   SPRING_URL        后端地址，默认 http://localhost:8080
 *   COLLAB_AI_SECRET  两个服务互相调用的密钥，必须与后端一致
 */
// 认仓库根上那份 .env，跟 Spring 的 spring.config.import 读的是同一个文件。
// 用 __dirname 而不是相对路径：从哪个目录起进程都一样。容器里没这个文件，
// dotenv 会跳过，compose 注入的环境变量本来就优先。
require('dotenv').config({
  path: require('path').join(__dirname, '..', '.env'),
  quiet: true
})

const { Server } = require('@hocuspocus/server')
const { TiptapTransformer } = require('@hocuspocus/transformer')
const { getSchema } = require('@tiptap/core')
const { updateYFragment } = require('y-prosemirror')
const Y = require('yjs')
const { extensions } = require('./extensions')
const { toMarkdown, markdownToNodes } = require('./markdown')

const PORT = Number(process.env.COLLAB_PORT || 1234)
const SPRING_URL = (process.env.SPRING_URL || 'http://localhost:8080').replace(/\/$/, '')
// 这个端口浏览器要连，所以是暴露的，而 /ai/* 能读写任何文档，只有持有密钥的后端能调
const AI_SECRET = process.env.COLLAB_AI_SECRET || ''
const BACKEND_TIMEOUT_MS = 10000

const FRAGMENT = 'default' // TipTap Collaboration 扩展的默认片段名
const schema = getSchema(extensions)

const log = (...args) => console.log(new Date().toISOString(), ...args)

/** 有改动还没存下的文档。值是上次保存失败的原因，没有失败过是 null */
const unsaved = new Map()

/** 用户能不能改这篇文档。不能看、或文档不存在时抛出 */
async function fetchCanEdit(documentId, token) {
  const res = await fetch(`${SPRING_URL}/api/documents/${encodeURIComponent(documentId)}`, {
    headers: { Authorization: `Bearer ${token}` },
    signal: AbortSignal.timeout(BACKEND_TIMEOUT_MS)
  })
  // 业务错误（无权访问、文档不存在）是 HTTP 200 加 code，只看 HTTP 状态会当成成功
  const result = res.ok ? await res.json() : null
  if (result?.code !== 200) throw new Error(result?.message ?? `HTTP ${res.status}`)
  return result.data.canEdit
}

/** 后端存取文档内容的内部接口，出错时返回真实的状态码 */
function callStorage(documentId, options) {
  return fetch(`${SPRING_URL}/internal/collab/documents/${encodeURIComponent(documentId)}`, {
    ...options,
    headers: { 'X-AI-Secret': AI_SECRET, 'Content-Type': 'application/json' },
    signal: AbortSignal.timeout(BACKEND_TIMEOUT_MS)
  })
}

/** 读存下的协同状态，还没存过时为 null。其他错误都抛出，不能当成空文档 */
async function loadState(documentId) {
  const res = await callStorage(documentId, { method: 'GET' })
  if (res.status === 404) return null
  if (!res.ok) throw new Error(`HTTP ${res.status} ${await res.text()}`)
  return new Uint8Array(await res.arrayBuffer())
}

/** 协同状态是真理源；Markdown 由它转换而来，给摘要、版本和下载用，所以一起存 */
async function saveState(documentId, doc) {
  const state = Buffer.from(Y.encodeStateAsUpdate(doc)).toString('base64')
  const res = await callStorage(documentId, {
    method: 'PUT',
    body: JSON.stringify({ state, markdown: documentMarkdown(doc) })
  })
  // 404 是文档已经删除，剩下的改动不用存
  if (!res.ok && res.status !== 404) throw new Error(`HTTP ${res.status} ${await res.text()}`)
}

const readBody = (req) => new Promise(resolve => {
  let s = ''
  req.on('data', c => { s += c })
  req.on('end', () => resolve(s))
})

const occurrences = (hay, needle) => needle ? hay.split(needle).length - 1 : 0

/** 文档现在的内容。有人打开时读内存里的，还没回存的改动也在里面 */
async function readMarkdown(documentId) {
  // hocuspocus v3 的 new Server() 返回的是包装层，文档在里面那个实例上
  const opened = server.hocuspocus.documents.get(documentId)
  if (opened) return documentMarkdown(opened)

  const doc = new Y.Doc()
  const state = await loadState(documentId)
  if (state) Y.applyUpdate(doc, state)
  return documentMarkdown(doc)
}

/** 作为一个编辑者修改文档，改动即刻广播。返回时已经存下，没存下来就抛出 */
async function editDocument(documentId, change) {
  const conn = await server.hocuspocus.openDirectConnection(documentId)
  try {
    let result
    await conn.transact(doc => { result = change(doc) })
    const failure = unsaved.get(documentId)
    if (failure) throw new Error(`修改没有保存下来，服务重启后会丢失，请稍后重试。原因: ${failure}`)
    return result
  } finally {
    await conn.disconnect()
  }
}

/**
 * 断开这篇文档的全部连接，编辑器会自动重连并重新鉴权。关的是底层的 WebSocket：
 * hocuspocus 自带的 closeConnections 只关文档这一层，编辑器不会重连。
 */
function disconnectAll(documentId) {
  const connections = server.hocuspocus.documents.get(documentId)?.getConnections() ?? []
  for (const connection of connections) {
    connection.webSocket.close(4205, 'Reset Connection')
  }
}

function documentMarkdown(doc) {
  return (TiptapTransformer.fromYdoc(doc, FRAGMENT).content || []).map(toMarkdown).join('\n\n')
}

// 编辑器的文档至少要有一个块，空 markdown 给一个空段落
function blocksFrom(markdown) {
  const nodes = markdownToNodes(markdown)
  return nodes.length ? nodes : [{ type: 'paragraph' }]
}

/** markdown → Y.Doc 二进制。纯函数：不认识 documentId，也不碰任何已存在的文档。 */
function ydocFromMarkdown(markdown) {
  const doc = TiptapTransformer.toYdoc({ type: 'doc', content: blocksFrom(markdown) }, FRAGMENT, extensions)
  try {
    return Y.encodeStateAsUpdate(doc)
  } finally {
    doc.destroy()
  }
}

/**
 * 把原文 old 换成 replacement，换成空就是删除。在原文盖到的那几个顶层块的 markdown 上替换，再和
 * 文档现有的内容逐层比较，只写不一样的字、列表项、单元格；没变的保留 CRDT 身份，别人同时编辑
 * 同一块也能合并。块的类型变了（段落改成标题）比较不了，这一块整个换掉。
 *
 * 不成对的标记按 CommonMark 规则当作普通文字保留，内容不会丢。
 */
function applyEdit(doc, old, replacement) {
  const nodes = TiptapTransformer.fromYdoc(doc, FRAGMENT).content || []
  const mds = nodes.map(toMarkdown)
  const full = mds.join('\n\n')
  const hits = occurrences(full, old)
  if (hits === 0) return { error: '未找到该段文本，文档可能已被修改，请重新读取' }
  if (hits > 1) return { error: `该段文本出现 ${hits} 次，请包含前后相邻的文字以确保唯一` }

  // 原文盖到的块：起点所在的块到终点所在的块（ends 是每块在全文里的结束位置）
  let pos = -2
  const ends = mds.map(md => (pos += md.length + 2))
  const start = full.indexOf(old)
  const end = start + old.length
  const from = ends.findIndex(e => e > start)
  const to = ends.findLastIndex((e, i) => e - mds[i].length < end)

  const nextMd = full.slice(ends[from] - mds[from].length, start) + replacement + full.slice(end, ends[to])
  const newNodes = nextMd.trim() ? markdownToNodes(nextMd) : []
  if (!newNodes.length) {
    doc.getXmlFragment(FRAGMENT).delete(from, to - from + 1)
    return { ok: true, removed: true }
  }
  if (nodes.slice(from, to + 1).some(node => node.type === 'image')) return { error: '图片节点只支持整块删除' }

  if (newNodes[0].type === nodes[from].type && nodes[from].attrs) {
    newNodes[0].attrs = { ...nodes[from].attrs, ...newNodes[0].attrs }
  }

  const next = { type: 'doc', content: [...nodes.slice(0, from), ...newNodes, ...nodes.slice(to + 1)] }
  // y-prosemirror 的内部函数，升级时可能变，所以 package.json 里写死了版本。最后一个参数是它自己用的缓存
  updateYFragment(doc, doc.getXmlFragment(FRAGMENT), schema.nodeFromJSON(next), { mapping: new Map(), isOMark: new Map() })
  return { ok: true, blocks: newNodes.length }
}

/**
 * 整篇换成 markdown 的内容（版本恢复），返回换掉之前的 markdown。在一个事务里删除再插入：
 * 打开着的编辑器一次收到完整的新内容，带着旧状态重连的客户端也不会把旧内容带回来。
 */
function overwrite(doc, markdown) {
  const previous = documentMarkdown(doc)
  const restored = TiptapTransformer.toYdoc({ type: 'doc', content: blocksFrom(markdown) }, FRAGMENT, extensions)
  const blocks = restored.getXmlFragment(FRAGMENT).toArray().map(block => block.clone())
  doc.transact(() => {
    const fragment = doc.getXmlFragment(FRAGMENT)
    fragment.delete(0, fragment.length)
    fragment.insert(0, blocks)
  })
  return { ok: true, previous }
}

const server = new Server({
  port: PORT,
  timeout: 30000,
  debounce: 2000,      // 停止编辑 2 秒后回存
  maxDebounce: 10000,  // 持续编辑时最迟 10 秒强制回存一次

  onRequest({ request, response }) {
    const { pathname } = new URL(request.url, 'http://localhost')
    if (!pathname.startsWith('/ai/')) return Promise.resolve()

    const send = (status, body) => {
      response.writeHead(status, { 'Content-Type': 'application/json; charset=utf-8' })
      response.end(JSON.stringify(body))
    }

    if (!AI_SECRET || request.headers['x-ai-secret'] !== AI_SECRET) {
      send(403, { error: '密钥不一致，请检查两个服务的 COLLAB_AI_SECRET' })
      return Promise.reject()
    }

    return readBody(request)
      .then(async raw => {
        const { documentId, markdown, old, new: replacement } = JSON.parse(raw)
        switch (pathname) {
          // 纯函数，不碰任何文档：新建文档时用它造出第一份协同状态
          case '/ai/convert':
            response.writeHead(200, { 'Content-Type': 'application/octet-stream' })
            return response.end(Buffer.from(ydocFromMarkdown(markdown)))
          // 返回整篇，分段由后端按字数做
          case '/ai/read':
            return send(200, { markdown: await readMarkdown(documentId) })
          case '/ai/replace': {
            const result = await editDocument(documentId, doc => applyEdit(doc, old, replacement))
            return send(result.error ? 409 : 200, result)
          }
          case '/ai/overwrite':
            return send(200, await editDocument(documentId, doc => overwrite(doc, markdown)))
          case '/ai/disconnect':
            disconnectAll(documentId)
            return send(200, { ok: true })
          default:
            return send(404, { error: '接口不存在' })
        }
      })
      .catch(e => {
        log(`[ai] ERROR ${pathname}: ${e.message}`)
        send(500, { error: e.message })
      })
      .then(() => Promise.reject())  // 已自行响应，阻止 hocuspocus 继续处理
  },

  async onAuthenticate({ token, documentName, connectionConfig }) {
    let canEdit
    try {
      canEdit = await fetchCanEdit(documentName, token)
    } catch (e) {
      log(`[auth] rejected doc=${documentName}: ${e.message}`)
      throw new Error('unauthorized')
    }
    // 只读协作者的连接设成只读：它发来的改动 Hocuspocus 不应用，也就不会广播给别人、被回存
    connectionConfig.readOnly = !canEdit
  },

  /**
   * 只从存下来的 CRDT 状态重建，没有就是空文档。
   *
   * 不在这里从 markdown 灌种：那样每个字符都是全新身份，而 yjs 的更新按身份寻址，
   * 断线期间攒下的更新会永远整合不进来。ydoc 由创建文档时的 /ai/convert 一次性建好，
   * 走到这里还没有的只能是真的空文档。
   */
  async onLoadDocument({ document, documentName }) {
    try {
      const state = await loadState(documentName)
      if (state) Y.applyUpdate(document, state)
      log(`[load] doc=${documentName} ${state ? `${state.length} bytes` : 'empty'}`)
    } catch (e) {
      // 读不到就不打开：当成空文档的话，下一次回存会把真实内容盖掉。抛出后 Hocuspocus 关连接、卸文档
      log(`[load] ERROR doc=${documentName}: ${e.message}`)
      throw e
    }
    // 之后有改动才需要保存，打开又关上、只读一遍都不存
    document.on('update', () => {
      if (!unsaved.has(documentName)) unsaved.set(documentName, null)
    })
  },

  /**
   * 失败只记下原因，不抛出：用户打字触发的保存没有人接这个错误，整个进程会退出。
   * Agent 的修改由 editDocument 检查有没有失败。
   */
  async onStoreDocument({ document, documentName }) {
    if (!unsaved.has(documentName)) return
    // 先清掉再存：保存期间又有改动的话会重新记上，下一次接着存
    unsaved.delete(documentName)
    try {
      await saveState(documentName, document)
      log(`[store] doc=${documentName}`)
    } catch (e) {
      unsaved.set(documentName, e.message)
      log(`[store] ERROR doc=${documentName}: ${e.message}`)
    }
  },

  /** 没存下来的改动只剩内存里这一份，抛出就不会卸载，下一次修改时再一起存 */
  async beforeUnloadDocument({ documentName }) {
    if (unsaved.has(documentName)) throw new Error(`doc=${documentName} 还有改动没有保存，先不卸载`)
  },

  async onConnect({ documentName }) {
    log(`[conn] + doc=${documentName}`)
  },
  async onDisconnect({ documentName, clientsCount }) {
    log(`[conn] - doc=${documentName}, remaining=${clientsCount}`)
  }
})

if (require.main === module) {
  server.listen().then(() => {
    log(`collab listening on :${PORT}, spring=${SPRING_URL}`)
    if (!AI_SECRET) {
      log('[ai] WARN COLLAB_AI_SECRET 未设置，和后端互相调用都会被拒绝，文档打不开，Agent 也无法读写')
    }
  })
}

module.exports = {
  server, extensions, FRAGMENT, documentMarkdown, applyEdit, overwrite, ydocFromMarkdown
}
