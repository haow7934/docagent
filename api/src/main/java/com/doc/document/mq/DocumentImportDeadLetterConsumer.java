package com.doc.document.mq;

import com.doc.document.service.DocumentService;
import org.apache.rocketmq.common.consumer.ConsumeFromWhere;
import org.apache.rocketmq.spring.annotation.RocketMQMessageListener;
import org.apache.rocketmq.spring.core.RocketMQListener;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

// 重试用完还没导入成功的文档，标成导入失败，用户在列表里能看到。
@Component
@RocketMQMessageListener(
        topic = DocumentMqConstants.IMPORT_DLQ_TOPIC,
        consumerGroup = DocumentMqConstants.IMPORT_DLQ_GROUP,
        // 死信 Topic 在第一条死信出现时才建，要从头消费，否则会漏掉这一条
        consumeFromWhere = ConsumeFromWhere.CONSUME_FROM_FIRST_OFFSET,
        consumeThreadNumber = 1
)
public class DocumentImportDeadLetterConsumer implements RocketMQListener<DocumentImportMessage> {

    @Autowired
    private DocumentService documentService;

    @Override
    public void onMessage(DocumentImportMessage message) {
        documentService.markImportFailed(message.documentId());
    }
}
