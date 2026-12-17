/**
 * @description 页面路由配置
 */
import { createRouter, createWebHistory } from 'vue-router'
import { decodeJwt } from '../utils/jwt'
import { clearSession, getRefreshToken } from '../utils/session'

// 运维页的文件不在仓库里，文件在时才注册
const aiopsPage = import.meta.glob('../views/aiops/AIOpsView.vue')['../views/aiops/AIOpsView.vue']

const routes = [
    { path: '/', redirect: '/login' },
    { path: '/index.html', redirect: '/login' },
    { path: '/login', component: () => import('../views/auth/LoginView.vue') },
    { path: '/register', component: () => import('../views/auth/RegisterView.vue') },
    { path: '/dashboard', component: () => import('../views/dashboard/IndexView.vue') },
    ...(aiopsPage ? [{ path: '/aiops', component: aiopsPage }] : []),
    { path: '/chat', redirect: '/dashboard' },
    // 对话页曾经是编辑器的一个「文档」，靠 docId === 'chat-mode' 分叉出来。
    // 留个跳转，旧链接和收藏还能用。
    { path: '/editor/chat-mode', redirect: '/chat' },
    // 文档在对话页右侧的面板里打开
    { path: '/editor/:id', redirect: to => ({ path: '/dashboard', query: { doc: to.params.id } }) }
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
