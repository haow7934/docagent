package com.doc.file.storage;

import io.minio.BucketExistsArgs;
import io.minio.GetObjectArgs;
import io.minio.ListObjectsArgs;
import io.minio.MakeBucketArgs;
import io.minio.MinioClient;
import io.minio.PutObjectArgs;
import io.minio.RemoveObjectArgs;
import io.minio.Result;
import io.minio.StatObjectArgs;
import io.minio.errors.ErrorResponseException;
import io.minio.messages.Item;
import org.springframework.stereotype.Component;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.util.function.Consumer;

// 统一 MinIO 读写。对象键和读取失败时的业务处理由调用方决定。
@Component
public class MinioStorage {

    private final MinioClient client;

    public MinioStorage(MinioClient client) {
        this.client = client;
    }

    // 流由调用方关闭，图片上传无需把文件整体读入内存。
    public void put(String bucket, String key, InputStream stream, long size, String contentType) throws Exception {
        ensureBucketExists(bucket);
        client.putObject(PutObjectArgs.builder()
                .bucket(bucket).object(key)
                .stream(stream, size, -1)
                .contentType(contentType)
                .build());
    }

    public void put(String bucket, String key, byte[] bytes, String contentType) throws Exception {
        put(bucket, key, new ByteArrayInputStream(bytes), bytes.length, contentType);
    }

    public byte[] get(String bucket, String key) throws Exception {
        try (InputStream stream = client.getObject(GetObjectArgs.builder().bucket(bucket).object(key).build())) {
            return stream.readAllBytes();
        }
    }

    public long size(String bucket, String key) throws Exception {
        return client.statObject(StatObjectArgs.builder().bucket(bucket).object(key).build()).size();
    }

    public void forEachKey(String bucket, String prefix, Consumer<String> action) throws Exception {
        for (Result<Item> item : client.listObjects(ListObjectsArgs.builder()
                .bucket(bucket).prefix(prefix).recursive(true).build())) {
            action.accept(item.get().objectName());
        }
    }

    public void delete(String bucket, String key) throws Exception {
        client.removeObject(RemoveObjectArgs.builder().bucket(bucket).object(key).build());
    }

    private void ensureBucketExists(String bucket) throws Exception {
        if (!client.bucketExists(BucketExistsArgs.builder().bucket(bucket).build())) {
            client.makeBucket(MakeBucketArgs.builder().bucket(bucket).build());
        }
    }

    public static boolean isMissing(Exception e) {
        if (e instanceof ErrorResponseException errorResponseException) {
            String code = errorResponseException.errorResponse().code();
            return "NoSuchBucket".equals(code)
                    || "NoSuchKey".equals(code)
                    || "NoSuchObject".equals(code);
        }
        String message = e.getMessage();
        return message != null
                && (message.contains("The specified bucket does not exist")
                || message.contains("The specified key does not exist")
                || message.contains("Object does not exist"));
    }
}
