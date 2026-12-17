package com.doc.document.mq;

import com.doc.common.exception.BusinessException;
import com.doc.common.mq.RocketMqSender;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.messaging.MessagingException;
import org.springframework.stereotype.Component;

// 文档消息使用文档 ID 作为键，删除事务回查也使用这个键。
@Slf4j
@Component
@RequiredArgsConstructor
public class DocumentMessageProducer {

    private final RocketMqSender sender;

    public void sendImport(String documentId) {
        sender.send(DocumentMqConstants.IMPORT_TOPIC, documentId, new DocumentImportMessage(documentId));
    }

    public void sendDelete(String documentId, String bucketName) {
        try {
            sender.sendInTransaction(DocumentMqConstants.DELETE_TOPIC, documentId,
                    new DocumentDeleteMessage(documentId, bucketName));
        } catch (MessagingException e) {
            log.error("删除消息发送失败: documentId={}", documentId, e);
            throw new BusinessException("文档删除失败，请稍后重试");
        }
    }
}
