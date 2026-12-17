import { computed, ref } from 'vue'
import { STORAGE_KEYS } from '../constants'

const SESSION_KEYS = [
  STORAGE_KEYS.ACCESS_TOKEN,
  STORAGE_KEYS.REFRESH_TOKEN,
  STORAGE_KEYS.GLOBAL_SESSION,
  'userId',
  'userName'
]

const accessToken = ref(localStorage.getItem(STORAGE_KEYS.ACCESS_TOKEN) || '')

export const isLoggedIn = computed(() => Boolean(accessToken.value))

export function getAccessToken() {
  return accessToken.value
}

export function setAccessToken(token) {
  accessToken.value = token || ''
  localStorage.setItem(STORAGE_KEYS.ACCESS_TOKEN, accessToken.value)
}

export function getRefreshToken() {
  return localStorage.getItem(STORAGE_KEYS.REFRESH_TOKEN) || ''
}

// 登录时存下，后端没有改名接口，所以不用再去拉
export const getUserId = () => localStorage.getItem('userId')
export const getUserName = () => localStorage.getItem('userName')

export function saveSession({ accessToken: token, refreshToken, user }) {
  setAccessToken(token)
  localStorage.setItem(STORAGE_KEYS.REFRESH_TOKEN, refreshToken)
  localStorage.setItem('userId', user.id)
  localStorage.setItem('userName', user.username)
}

export function clearSession() {
  accessToken.value = ''
  SESSION_KEYS.forEach(key => localStorage.removeItem(key))
}
