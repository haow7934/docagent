/**
 * 读 Agent 任务的进度流（SSE）。
 *
 * 浏览器自带的 EventSource 只能发 GET、带不了 Authorization 头，这里用
 * fetch-event-source：SSE 的解析、记住最后一个事件 id、断线后带 Last-Event-ID 重连都由它做。
 * 断线重连时它会原样重发同一个请求（POST 的请求体也一起），服务端靠请求里的
 * idempotencyKey 认出是同一次提交，接上原来的运行，不会再跑一遍。
 */
import { fetchEventSource } from '@microsoft/fetch-event-source'
import router from '../router'
import { clearSession, getAccessToken } from '../utils/session'
import { refreshAccessToken } from '../utils/tokenRefresh'

/** 任务停下时的最后一个事件，数据是任务快照 */
const END_EVENTS = new Set(['task_finished', 'task_waiting_user', 'task_cancelled'])

/** 不重连：参数不对、没有权限、任务不存在、不在等用户 */
class FatalError extends Error {}
/** 重连：令牌刚换过、服务端暂时不可用、流没到结束事件就断了 */
class RetriableError extends Error {}

/**
 * 读一个任务的进度流，直到结束事件。
 *
 * @param path    `/agent/tasks`、`/agent/tasks/{id}/continue` 或 `/agent/tasks/{id}/events`
 * @param body    POST 的请求体；不传就是 GET，用来接上一个已经在跑的任务
 * @param onEvent 每个事件调一次：`(type, data)`
 * @returns 结束事件里的任务快照
 */
export function streamTask(path, { body, onEvent } = {}) {
  const controller = new AbortController()
  return new Promise((resolve, reject) => {
    let ended = false
    fetchEventSource('/api' + path, {
      method: body ? 'POST' : 'GET',
      headers: body ? { 'Content-Type': 'application/json' } : {},
      body: body ? JSON.stringify(body) : undefined,
      signal: controller.signal,
      openWhenHidden: true, // 切换标签页时继续接收任务进度
      // 每次连接、重连都取当时的令牌，中途刷新过也不会拿旧的去连
      fetch: (url, init) => fetch(url, {
        ...init,
        headers: { ...init.headers, Authorization: `Bearer ${getAccessToken()}` }
      }),
      async onopen(res) {
        if (res.ok && (res.headers.get('content-type') || '').startsWith('text/event-stream')) return
        if (res.status === 401) {
          try {
            await refreshAccessToken()
          } catch {
            clearSession()
            router.push('/login')
            throw new FatalError('登录已过期，请重新登录。')
          }
          throw new RetriableError()
        }
        // 部署时 nginx 回的 502 之类：等一会儿再连
        if (res.status >= 500 || res.status === 429) throw new RetriableError()
        const message = (await res.json().catch(() => null))?.message
        throw new FatalError(message || `Request failed (${res.status})`)
      },
      onmessage(event) {
        if (!event.event) return
        const data = event.data ? JSON.parse(event.data) : null
        onEvent?.(event.event, data)
        if (END_EVENTS.has(event.event)) {
          ended = true
          controller.abort()
          resolve(data)
        }
      },
      onclose() {
        // 流没到结束事件就关了（比如后端重启）：当作断线，接着连
        if (!ended) throw new RetriableError()
      },
      onerror(error) {
        // 其余的交给库按服务端给的 retry 间隔重连
        if (error instanceof FatalError) throw error
      }
    }).catch(reject)
  })
}
