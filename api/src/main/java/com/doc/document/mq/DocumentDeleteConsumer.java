package com.doc.document.mq;

import com.doc.document.service.DocumentContentService;
import org.apache.rocketmq.spring.annotation.RocketMQMessageListener;
import org.apache.rocketmq.spring.core.RocketMQListener;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * 清理已删除文档的存储：正文、协同状态和各版本正文。已经不在的对象会跳过，所以重复消费无害。
 * 删不掉就抛出异常重试，用默认的 16 次，前后将近 5 小时，存储中断一阵也能等到恢复。
 */
@Component
@RocketMQMessageListener(
        topic = DocumentMqConstants.DELETE_TOPIC,
        consumerGroup = DocumentMqConstants.DELETE_GROUP,
        consumeThreadNumber = 4
)
public class DocumentDeleteConsumer implements RocketMQListener<DocumentDeleteMessage> {

    @Autowired
    private DocumentContentService documentContentService;

    @Override
    public void onMessage(DocumentDeleteMessage message) {
        documentContentService.deleteContent(message.documentId(), message.bucketName());
    }
}
