package com.doc.documentservice.service.impl;

import com.doc.common.exception.BusinessException;
import com.doc.common.security.RequestUserContext;
import com.doc.common.utils.UserBucketUtils;
import com.doc.documentservice.entity.FileMetadata;
import com.doc.documentservice.service.FileMetadataService;
import com.doc.documentservice.service.FileService;
import io.minio.BucketExistsArgs;
import io.minio.GetObjectArgs;
import io.minio.MakeBucketArgs;
import io.minio.MinioClient;
import io.minio.PutObjectArgs;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import org.springframework.web.multipart.MultipartFile;

import java.io.InputStream;
import java.util.UUID;

/**
 * 文件存在当前用户的 MinIO 桶里，对象名是 fileId 加扩展名；文件名、类型、桶和对象名记在 file_metadata 表。
 */
@Service
public class FileServiceImpl implements FileService {

    @Autowired
    private RequestUserContext requestUserContext;

    @Autowired
    private FileMetadataService fileMetadataService;

    @Autowired
    private MinioClient minioClient;

    @Override
    public String upload(MultipartFile file) {
        String bucketName = UserBucketUtils.bucketNameForUser(requestUserContext.getRequiredUserId());
        String fileId = UUID.randomUUID().toString();
        String fileName = file.getOriginalFilename();
        String extension = StringUtils.getFilenameExtension(fileName);
        String objectKey = fileId + (extension == null ? "" : "." + extension);

        try (InputStream inputStream = file.getInputStream()) {
            // 用户的桶在他第一次上传或建文档时才建
            if (!minioClient.bucketExists(BucketExistsArgs.builder().bucket(bucketName).build())) {
                minioClient.makeBucket(MakeBucketArgs.builder().bucket(bucketName).build());
            }
            minioClient.putObject(PutObjectArgs.builder()
                    .bucket(bucketName)
                    .object(objectKey)
                    .stream(inputStream, file.getSize(), -1)
                    .contentType(file.getContentType())
                    .build());
        } catch (Exception e) {
            throw new RuntimeException("文件上传失败: " + e.getMessage(), e);
        }

        FileMetadata metadata = new FileMetadata();
        metadata.setFileId(fileId);
        metadata.setFileName(fileName);
        metadata.setOriginalFileName(fileName);
        metadata.setFileType(file.getContentType());
        metadata.setFileSize(file.getSize());
        metadata.setBucketName(bucketName);
        metadata.setObjectKey(objectKey);
        metadata.setCreateBy("system");
        fileMetadataService.saveMetadata(metadata);
        return fileId;
    }

    @Override
    public byte[] download(String fileId) {
        FileMetadata metadata = fileMetadataService.getMetadata(fileId);
        if (metadata == null) {
            throw new BusinessException("文件不存在: " + fileId);
        }
        try (InputStream inputStream = minioClient.getObject(GetObjectArgs.builder()
                .bucket(metadata.getBucketName())
                .object(metadata.getObjectKey())
                .build())) {
            return inputStream.readAllBytes();
        } catch (Exception e) {
            throw new RuntimeException("文件下载失败: " + e.getMessage(), e);
        }
    }

}
