package com.doc.document.service;

import com.doc.common.exception.BusinessException;
import com.doc.file.storage.MinioStorage;
import com.doc.file.util.UserBucketUtil;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

// 管理 MinIO 中的文档正文、协同状态和版本正文。
@Service
public class DocumentContentService {

    private static final Logger logger = LoggerFactory.getLogger(DocumentContentService.class);

    private static final String MARKDOWN = "text/markdown; charset=UTF-8";

    private final MinioStorage storage;

    public DocumentContentService(MinioStorage storage) {
        this.storage = storage;
    }

    // 获取文档内容在MinIO中的存储键
    public String getObjectName(String documentId) {
        return "document-content/" + documentId + ".md";
    }

    /**
     * 获取文档所在用户桶
     * @param userId 用户ID
     * @return MinIO桶名
     */
    public String getBucketName(Long userId) {
        return UserBucketUtil.bucketNameForUser(userId);
    }

    // 保存文档内容到指定MinIO桶。
    public void saveContent(String documentId, String bucketName, String content) {
        try {
            String contentKey = getObjectName(documentId);
            byte[] contentBytes = content.getBytes(StandardCharsets.UTF_8);

            logger.info("Saving document content to MinIO, bucket: {}, key: {}, size: {} bytes",
                    bucketName, contentKey, contentBytes.length);

            storage.put(bucketName, contentKey, contentBytes, MARKDOWN);
            logger.info("Document content saved successfully, documentId: {}", documentId);
        } catch (Exception e) {
            logger.error("Failed to save document content to MinIO, documentId: {}", documentId, e);
            throw new BusinessException("文档内容保存失败: " + e.getMessage());
        }
    }

    // 从指定MinIO桶读取文档内容。
    public String getContent(String documentId, String bucketName) {
        try {
            String contentKey = getObjectName(documentId);
            logger.info("Getting document content from MinIO, bucket: {}, key: {}", bucketName, contentKey);

            String content = new String(storage.get(bucketName, contentKey), StandardCharsets.UTF_8);
            logger.info("Document content retrieved successfully, documentId: {}, size: {} bytes",
                    documentId, content.length());
            return content;
        } catch (Exception e) {
            // 只有对象确实不在才返回 null；MinIO 超时、连不上时如实报错，不当成空正文
            if (MinioStorage.isMissing(e)) {
                return null;
            }
            throw new BusinessException("读取文档内容失败: " + e.getMessage());
        }
    }

    // 文档正文的字节数，取自对象元数据而不下载正文；取不到返回 -1。
    public long getContentSize(String documentId, String bucketName) {
        try {
            return storage.size(bucketName, getObjectName(documentId));
        } catch (Exception e) {
            logger.debug("Failed to stat document content, documentId: {}, error: {}",
                    documentId, e.getMessage());
            return -1L;
        }
    }

    // 删除指定桶中文档的全部对象：正文、协同状态和各版本的正文。已经不在的对象跳过。
    public void deleteContent(String documentId, String bucketName) {
        List<String> keys = new ArrayList<>(List.of(getObjectName(documentId), ydocObjectName(documentId)));
        try {
            storage.forEachKey(bucketName, versionPrefix(documentId), keys::add);
        } catch (Exception e) {
            if (!MinioStorage.isMissing(e)) {
                throw new BusinessException("文档内容删除失败: " + e.getMessage());
            }
        }
        for (String key : keys) {
            try {
                storage.delete(bucketName, key);
            } catch (Exception e) {
                // 已经不在就是要的结果：删到一半失败后重删，前面删掉的那些会落到这里
                if (!MinioStorage.isMissing(e)) {
                    throw new BusinessException("文档内容删除失败: " + e.getMessage());
                }
            }
        }
        logger.info("Document content deleted, documentId: {}, bucket: {}, objects: {}", documentId, bucketName, keys.size());
    }

    // 保存一个版本的正文。按版本 id 存，因为版本号不保证唯一。
    public void saveVersionContent(String documentId, String versionId, String bucketName, String content) {
        byte[] bytes = content.getBytes(StandardCharsets.UTF_8);
        try {
            storage.put(bucketName, versionObjectName(documentId, versionId), bytes, MARKDOWN);
        } catch (Exception e) {
            throw new BusinessException("版本正文保存失败: " + e.getMessage());
        }
    }

    // 读一个版本的正文。
    public String getVersionContent(String documentId, String versionId, String bucketName) {
        try {
            byte[] bytes = storage.get(bucketName, versionObjectName(documentId, versionId));
            return new String(bytes, StandardCharsets.UTF_8);
        } catch (Exception e) {
            throw new BusinessException("版本正文读取失败: " + e.getMessage());
        }
    }

    private String versionPrefix(String documentId) {
        return "document-versions/" + documentId + "/";
    }

    private String versionObjectName(String documentId, String versionId) {
        return versionPrefix(documentId) + versionId + ".md";
    }

    /**
     * 保存协同文档的 CRDT 状态（Y.Doc 二进制）。
     *
     * <p>它才是协同的真理源：markdown 只描述"文档长什么样"，丢掉了每个字符的
     * 身份标识，而 yjs 的更新按这些标识寻址。从 markdown 重建的文档身份全新，
     * 断线期间攒下的更新将永远无法合并，重连的客户端还会把内容合并成两份。</p>
     */
    public void saveYdocState(String documentId, String bucketName, byte[] state) {
        try {
            storage.put(bucketName, ydocObjectName(documentId), state, "application/octet-stream");
            logger.debug("Ydoc state saved, documentId: {}, size: {} bytes", documentId, state.length);
        } catch (Exception e) {
            logger.error("Failed to save ydoc state, documentId: {}", documentId, e);
            throw new BusinessException("协同状态保存失败: " + e.getMessage());
        }
    }

    // 读取协同文档的 CRDT 状态，对象不在返回 null；存储出错时抛异常，不当成没有。
    public byte[] getYdocState(String documentId, String bucketName) {
        try {
            return storage.get(bucketName, ydocObjectName(documentId));
        } catch (Exception e) {
            // 只有对象确实不在才返回 null（协同服务据此从空文档开始）；MinIO 超时、连不上时如实报错，
            // 否则协同服务会把它当空文档打开，下一次回存就把真实内容盖掉
            if (MinioStorage.isMissing(e)) {
                return null;
            }
            throw new BusinessException("读取协同状态失败: " + e.getMessage());
        }
    }

    private String ydocObjectName(String documentId) {
        return "document-content/" + documentId + ".ydoc";
    }
}
