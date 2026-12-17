/**
 * @description 页面路由配置
 */
import { createRouter, createWebHistory } from 'vue-router'
import { decodeJwt } from '../utils/jwt'
import { clearSession, getRefreshToken } from '../utils/session'

// 根地址进主界面；没登录的由下面的守卫送去登录页
const routes = [
    { path: '/', redirect: '/dashboard' },
    { path: '/index.html', redirect: '/dashboard' },
    { path: '/login', component: () => import('../views/auth/LoginView.vue') },
    { path: '/register', component: () => import('../views/auth/RegisterView.vue') },
    { path: '/dashboard', component: () => import('../views/dashboard/IndexView.vue') }
]

const router = createRouter({
    history: createWebHistory(),
    routes
})

// 访问令牌会自动续，登录是否有效看刷新令牌：过期了就清掉本地登录状态，
// 不然页面会先显示成已登录，发出第一个请求才被踢回登录页
router.beforeEach((to, from, next) => {
    if (to.path === '/login' || to.path === '/register') return next()
    const exp = decodeJwt(getRefreshToken())?.exp
    if (!exp || exp * 1000 <= Date.now()) {
        clearSession()
        return next('/login')
    }
    next()
})

export default router
