package com.doc.documentservice.service;

import com.doc.documentservice.entity.FileMetadata;

/**
 * 文件元数据服务。只看当前请求用户的桶。
 */
public interface FileMetadataService {

    /** 不在当前用户桶里的文件当作不存在，返回 null */
    FileMetadata getMetadata(String fileId);

    void saveMetadata(FileMetadata fileMetadata);

}
