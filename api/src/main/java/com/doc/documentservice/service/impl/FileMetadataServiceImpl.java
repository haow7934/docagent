package com.doc.documentservice.service.impl;

import com.doc.documentservice.entity.FileMetadata;
import com.doc.documentservice.mapper.FileMetadataMapper;
import com.doc.documentservice.service.FileMetadataService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;

/**
 * 文件元数据服务实现类
 */
@Service
public class FileMetadataServiceImpl implements FileMetadataService {

    @Autowired
    private FileMetadataMapper fileMetadataMapper;

    @Override
    public FileMetadata getMetadata(String fileId) {
        return fileMetadataMapper.selectByFileId(fileId);
    }

    @Override
    public void saveMetadata(FileMetadata fileMetadata) {
        fileMetadata.setCreateTime(LocalDateTime.now());
        fileMetadata.setUpdateTime(LocalDateTime.now());
        fileMetadata.setStatus("ACTIVE");
        fileMetadataMapper.insert(fileMetadata);
    }

}
