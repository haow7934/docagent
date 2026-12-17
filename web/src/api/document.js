/**
 * @description 文档业务 API
 */
import request from '../utils/request'

export const docApi = {
    // 获取用户所有的文档列表
    getUserDocs: (userId) => {
        return request.get(`/documents/user/${userId}`)
    },

    // 获取单个文档详情（含 content 和 summary）
    getDocDetail: (id) => {
        return request.get(`/documents/${id}`)
    },

    // 正文字符统计（服务端剥标签后统计）
    getDocStats: (id) => {
        return request.get(`/documents/${id}/stats`)
    },

    // 新增全文搜索接口
    searchDocs: (keyword) => {
        return request.get('/documents/search', {
            params: { keyword }
        })
    },

    // 上传 Markdown 文件建文档：后端存好原件就返回，协同状态在后台建，建好之前文档是「导入中」
    uploadDoc: (file) => {
        const form = new FormData()
        form.append('file', file)
        return request.post('/documents/upload', form)
    },

    // 更新文档内容 (保存编辑)
    updateDoc: (id, data) => {
        return request.put(`/documents/${id}`, data)
    },

    // 获取文档所有历史版本
    getVersions: (id) => {
        return request.get(`/documents/${id}/versions`)
    },

    // 恢复到指定版本
    restoreVersion: (id, versionNumber) => {
        return request.post(`/documents/${id}/restore/${versionNumber}`)
    },

    // Delete document
    deleteDoc: (id) => {
        return request.delete(`/documents/${id}`)
    },

    // 共享，或把已共享的人改成新权限
    grantCollaborator: (id, collaboratorUserId, role = 'editor') => {
        return request.post(`/documents/${id}/collaborators/${collaboratorUserId}`, null, {
            params: { role }
        })
    },

    revokeCollaborator: (id, collaboratorUserId) => {
        return request.delete(`/documents/${id}/collaborators/${collaboratorUserId}`)
    },

    // 所有者排第一，其余按共享时间
    getCollaborators: (id) => {
        return request.get(`/documents/${id}/collaborators`)
    }
}
