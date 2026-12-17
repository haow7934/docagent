import { getAccessToken } from './session'

export function decodeJwt(token) {
  try {
    const parts = token.split('.')
    if (parts.length !== 3) return null
    const payload = parts[1]
    const decoded = atob(payload.replace(/-/g, '+').replace(/_/g, '/'))
    return JSON.parse(decoded)
  } catch {
    return null
  }
}

export function isAdmin() {
  const token = getAccessToken()
  return Boolean(token) && decodeJwt(token)?.role === 'ADMIN'
}
