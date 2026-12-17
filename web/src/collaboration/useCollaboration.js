/**
 * 实时协同状态（yjs + Hocuspocus）。
 *
 * 模块级单例：同一时刻只协同一篇文档。谁打开文档谁负责启停，面板只负责展示
 * 和授权。加入协同后，同步与合并全部由 yjs 处理，协同服务在停止编辑后
 * 交给后端保存。
 */
import { ref, shallowRef, markRaw } from 'vue'
import { HocuspocusProvider } from '@hocuspocus/provider'
import { getAccessToken, getUserId, getUserName } from '../utils/session'

// 光标颜色按用户 id 取，同一个人在每个人的屏幕上都是同一个颜色
const USER_COLORS = [
  '#3b5bdb', '#f56c6c', '#67c23a', '#e6a23c', '#909399',
  '#b37feb', '#36cfc9', '#ff85c0', '#597ef7', '#ffc53d'
]

// provider 持有 yjs Doc，绝不能被 Vue 深度代理（yjs 依赖对象身份判断）
const provider = shallowRef(null)
const connectionError = ref('')
const collabUser = ref(null)
// 这条连接是不是只读，鉴权通过时由协同服务告知，还没通过时是 null。
// 权限变了协同服务会断开重连，重连后这里跟着变
const readOnly = ref(null)

/**
 * 以当前登录的用户连上这篇文档。换文档就是断掉重连——文档 id 在这里传，不在 useCollaboration
 * 里闭包住，否则换了文档还连着上一篇。
 */
function startCollaboration(documentId) {
  stopCollaboration()
  connectionError.value = ''
  readOnly.value = null
  collabUser.value = {
    name: getUserName(),
    color: USER_COLORS[Number(getUserId()) % USER_COLORS.length]
  }

  const scheme = location.protocol === 'https:' ? 'wss' : 'ws'
  const instance = new HocuspocusProvider({
    url: `${scheme}://${location.host}/collab`,
    name: documentId,
    // 每次（重新）连接时取当时的令牌，而不是启动时那一个
    token: () => getAccessToken() || 'anonymous',
    onAuthenticated: ({ scope }) => {
      readOnly.value = scope === 'readonly'
    },
    onAuthenticationFailed: () => {
      connectionError.value = '连接失败：没有访问权限，或文档已删除'
      stopCollaboration()
    }
  })

  provider.value = markRaw(instance)
}

function stopCollaboration() {
  const instance = provider.value
  if (instance) {
    try { instance.destroy() } catch { /* 已断开 */ }
  }
  provider.value = null
}

export function useCollaboration() {
  return {
    provider,
    collabUser,
    readOnly,
    connectionError,
    startCollaboration,
    stopCollaboration
  }
}
