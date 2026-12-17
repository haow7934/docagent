package com.doc.file.service;

import com.doc.common.exception.BusinessException;
import com.doc.common.security.RequestUserContext;
import com.doc.file.entity.FileMetadata;
import com.doc.file.mapper.FileMetadataMapper;
import com.doc.file.storage.MinioStorage;
import com.doc.file.util.ImageTypeUtil;
import com.doc.file.util.UserBucketUtil;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import org.springframework.web.multipart.MultipartFile;

import java.io.InputStream;
import java.time.LocalDateTime;
import java.util.UUID;

// 文件存在当前用户的 MinIO 桶里，对象名是 fileId 加扩展名；文件名、类型、桶和对象名记在 file_metadata 表。
@Service
public class FileService {

    private final RequestUserContext requestUserContext;
    private final FileMetadataMapper fileMetadataMapper;
    private final MinioStorage storage;

    public FileService(RequestUserContext requestUserContext, FileMetadataMapper fileMetadataMapper,
                       MinioStorage storage) {
        this.requestUserContext = requestUserContext;
        this.fileMetadataMapper = fileMetadataMapper;
        this.storage = storage;
    }

    // 上传一张图片，不是图片时报错
    public String upload(MultipartFile file) {
        String bucketName = UserBucketUtil.bucketNameForUser(requestUserContext.getRequiredUserId());
        String fileId = UUID.randomUUID().toString();
        String fileName = file.getOriginalFilename();
        String extension = StringUtils.getFilenameExtension(fileName);
        String objectKey = fileId + (extension == null ? "" : "." + extension);

        try (InputStream header = file.getInputStream();
             InputStream inputStream = file.getInputStream()) {
            // 预览不要求登录，存进来的文件任何人都能取到，所以只收图片
            if (ImageTypeUtil.detect(header.readNBytes(ImageTypeUtil.HEADER_LENGTH)) == null) {
                throw new BusinessException("仅支持 PNG、JPEG、GIF、WebP 格式的图片");
            }
            storage.put(bucketName, objectKey, inputStream, file.getSize(), file.getContentType());
        } catch (Exception e) {
            throw new BusinessException("文件上传失败: " + e.getMessage());
        }

        FileMetadata metadata = new FileMetadata();
        metadata.setFileId(fileId);
        metadata.setFileName(fileName);
        metadata.setOriginalFileName(fileName);
        metadata.setFileType(file.getContentType());
        metadata.setFileSize(file.getSize());
        metadata.setBucketName(bucketName);
        metadata.setObjectKey(objectKey);
        metadata.setStatus("ACTIVE");
        metadata.setCreateBy("system");
        metadata.setCreateTime(LocalDateTime.now());
        metadata.setUpdateTime(metadata.getCreateTime());
        fileMetadataMapper.insert(metadata);
        return fileId;
    }

    // 按文件元数据中保存的桶和对象键读取图片。
    public byte[] download(String fileId) {
        FileMetadata metadata = fileMetadataMapper.selectByFileId(fileId);
        if (metadata == null) {
            throw new BusinessException("文件不存在: " + fileId);
        }
        try {
            return storage.get(metadata.getBucketName(), metadata.getObjectKey());
        } catch (Exception e) {
            throw new RuntimeException("文件下载失败: " + e.getMessage(), e);
        }
    }

}
