/**
 * @description 用户模块 API 接口
 */
import request from '../utils/request'

export const userApi = {
    // Sign in接口
    login: (data) => request.post('/users/login', data),
    // 注册接口
    register: (data) => request.post('/users/register', data),

    getUserByUsername: (username) => {
        return request.get('/users/lookup', {
            params: { username }
        })
    }
}
