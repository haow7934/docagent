package com.doc.document.mq;

// 清理一篇已删除文档的存储。数据库记录已经不在，所以桶名也要带上。
public record DocumentDeleteMessage(String documentId, String bucketName) {
}
