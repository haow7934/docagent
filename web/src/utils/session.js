import { ref } from 'vue'

const SESSION_KEYS = ['accessToken', 'refreshToken', 'userId', 'userName']

// 响应式：tokenRefresh.js 盯着它，每换一个访问令牌就重新定下次刷新的时间
const accessToken = ref(localStorage.getItem('accessToken') || '')

export function getAccessToken() {
  return accessToken.value
}

export function setAccessToken(token) {
  accessToken.value = token || ''
  localStorage.setItem('accessToken', accessToken.value)
}

export function getRefreshToken() {
  return localStorage.getItem('refreshToken') || ''
}

// 登录时存下，后端没有改名接口，所以不用再去拉
export const getUserId = () => localStorage.getItem('userId')
export const getUserName = () => localStorage.getItem('userName')

export function saveSession({ accessToken: token, refreshToken, user }) {
  setAccessToken(token)
  localStorage.setItem('refreshToken', refreshToken)
  localStorage.setItem('userId', user.id)
  localStorage.setItem('userName', user.username)
}

export function clearSession() {
  accessToken.value = ''
  SESSION_KEYS.forEach(key => localStorage.removeItem(key))
}
