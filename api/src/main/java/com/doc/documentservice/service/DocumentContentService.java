package com.doc.documentservice.service;

/**
 * 文档内容服务接口
 * 负责文档内容的存储和读取（存储到MinIO）
 */
public interface DocumentContentService {

    /**
     * 保存文档内容到指定MinIO桶。
     */
    boolean saveContent(String documentId, String bucketName, String content);

    /**
     * 从指定MinIO桶读取文档内容。
     */
    String getContent(String documentId, String bucketName);

    /**
     * 文档正文的字节数，取自对象元数据而不下载正文；取不到返回 -1。
     */
    long getContentSize(String documentId, String bucketName);

    /**
     * 删除指定桶中文档的全部对象：正文、协同状态和各版本的正文。已经不在的对象跳过。
     */
    void deleteContent(String documentId, String bucketName);

    /**
     * 保存一个版本的正文。按版本 id 存，因为版本号不保证唯一。
     */
    void saveVersionContent(String documentId, String versionId, String bucketName, String content);

    /**
     * 读一个版本的正文。
     */
    String getVersionContent(String documentId, String versionId, String bucketName);

    /**
     * 更新指定MinIO桶中的文档内容。
     */
    boolean updateContent(String documentId, String bucketName, String content);

    /**
     * 获取文档所在用户桶
     * @param userId 用户ID
     * @return MinIO桶名
     */
    String getBucketName(Long userId);

    /**
     * 获取文档内容对象名
     * @param documentId 文档ID
     * @return MinIO对象名
     */
    String getObjectName(String documentId);

    /**
     * 保存协同文档的 CRDT 状态（Y.Doc 二进制）。
     *
     * <p>它才是协同的真理源：markdown 只描述"文档长什么样"，丢掉了每个字符的
     * 身份标识，而 yjs 的更新按这些标识寻址。从 markdown 重建的文档身份全新，
     * 断线期间攒下的更新将永远无法合并，重连的客户端还会把内容合并成两份。</p>
     */
    boolean saveYdocState(String documentId, String bucketName, byte[] state);

    /**
     * 读取协同文档的 CRDT 状态，对象不在返回 null；存储出错时抛异常，不当成没有。
     */
    byte[] getYdocState(String documentId, String bucketName);
}
