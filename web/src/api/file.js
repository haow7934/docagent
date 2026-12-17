/**
 * @description 文件模块 API 接口
 */
import request from '../utils/request'

export const fileApi = {
    /**
     * 单文件上传 (FormData 格式)
     * @param {File} rawFile 原生文件对象 (从 input type="file" 中获取)
     */
    upload: (rawFile) => {
        const formData = new FormData()
        formData.append('file', rawFile)
        return request.post('/files/upload', formData)
    }
}
