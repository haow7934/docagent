package com.doc.documentservice.service;

import org.springframework.web.multipart.MultipartFile;

/**
 * 编辑器图片的存取
 */
public interface FileService {

    /**
     * 单文件上传
     */
    String upload(MultipartFile file);

    /**
     * 文件下载。桶和权限都取自当前请求的用户。
     */
    byte[] download(String fileId);

}
