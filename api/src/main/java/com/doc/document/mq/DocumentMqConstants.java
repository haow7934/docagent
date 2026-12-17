package com.doc.document.mq;

// 文档业务的 Topic 和消费组。带项目名前缀，和共用同一个 Broker 的其他项目分开。
public final class DocumentMqConstants {

    // 上传的 Markdown 文件在后台建协同状态
    public static final String IMPORT_TOPIC = "docagent-document-import";
    public static final String IMPORT_GROUP = "docagent-document-import-group";

    // 重试用完的导入消息，RocketMQ 自动放进这个 Topic
    public static final String IMPORT_DLQ_TOPIC = "%DLQ%" + IMPORT_GROUP;
    public static final String IMPORT_DLQ_GROUP = "docagent-document-import-dlq-group";

    // 删除文档后在后台清理存储
    public static final String DELETE_TOPIC = "docagent-document-delete";
    public static final String DELETE_GROUP = "docagent-document-delete-group";

    private DocumentMqConstants() {
    }
}
