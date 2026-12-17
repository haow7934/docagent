package com.doc.document.mq;

import com.doc.document.service.DocumentService;
import org.apache.rocketmq.spring.annotation.RocketMQMessageListener;
import org.apache.rocketmq.spring.core.RocketMQListener;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * 导入上传的文档。抛出异常就由 RocketMQ 重新投递，隔 10 秒、30 秒各重试一次；
 * 还不行就进死信队列，由 {@link DocumentImportDeadLetterConsumer} 标成导入失败。
 */
@Component
@RocketMQMessageListener(
        topic = DocumentMqConstants.IMPORT_TOPIC,
        consumerGroup = DocumentMqConstants.IMPORT_GROUP,
        consumeThreadNumber = 4,
        maxReconsumeTimes = 2
)
public class DocumentImportConsumer implements RocketMQListener<DocumentImportMessage> {

    @Autowired
    private DocumentService documentService;

    @Override
    public void onMessage(DocumentImportMessage message) {
        documentService.importFile(message.documentId());
    }
}
