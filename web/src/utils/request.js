/**
 * @description Axios 全局请求封装工具
 */
import axios from 'axios'
import { ElMessage } from 'element-plus'
import router from '../router'
import { clearSession, getAccessToken } from './session'
import { refreshAccessToken } from './tokenRefresh'

const service = axios.create({
    baseURL: '/api',
    timeout: 300000
})

service.interceptors.request.use(
    config => {
        const token = getAccessToken()
        if (token) {
            config.headers['Authorization'] = 'Bearer ' + token
        }
        return config
    },
    error => Promise.reject(error)
)

// 接口都返回 Result：业务错误是 HTTP 200 加 code，令牌失效是 HTTP 401
service.interceptors.response.use(
    response => {
        const res = response.data
        if (res.code === 200) {
            return res
        }
        ElMessage.error(res.message || '操作失败')
        return Promise.reject(new Error(res.message || 'Error'))
    },
    error => {
        if (error.response?.status === 401) {
            return retryWithNewToken(error.config)
        }
        ElMessage.error('请求失败，请稍后重试。')
        return Promise.reject(error)
    }
)

/** 访问令牌过期就换一个，把原请求重发一次；刷新令牌也失效才退出登录。 */
async function retryWithNewToken(config) {
    if (!config._retried) {
        try {
            await refreshAccessToken()
            config._retried = true
            return service(config)  // 请求拦截器会带上新令牌
        } catch {
            // 换不到新令牌，往下走退出登录
        }
    }
    ElMessage.error('登录已过期，请重新登录。')
    clearSession()
    router.push('/login')
    return Promise.reject(new Error('Unauthorized'))
}

export default service
