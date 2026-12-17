package com.doc.document.mq;

import com.doc.document.mapper.DocumentMapper;
import com.doc.document.service.DocumentService;
import org.apache.rocketmq.spring.annotation.RocketMQTransactionListener;
import org.apache.rocketmq.spring.core.RocketMQLocalTransactionListener;
import org.apache.rocketmq.spring.core.RocketMQLocalTransactionState;
import org.apache.rocketmq.spring.support.RocketMQHeaders;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.messaging.Message;

/**
 * 删除文档的事务消息：半消息先发到 Broker，消费者还收不到；这里删掉数据库记录后提交，消息才投递。
 * 这样记录删了就一定会清理存储，记录没删掉就不会去动存储。
 */
@RocketMQTransactionListener
public class DocumentDeleteTransactionListener implements RocketMQLocalTransactionListener {

    private static final Logger log = LoggerFactory.getLogger(DocumentDeleteTransactionListener.class);

    @Autowired
    private DocumentService documentService;

    @Autowired
    private DocumentMapper documentMapper;

    // 半消息发送成功后，在发送的线程里执行。
    @Override
    public RocketMQLocalTransactionState executeLocalTransaction(Message message, Object arg) {
        String documentId = documentId(message);
        try {
            documentService.deleteRecords(documentId);
            return RocketMQLocalTransactionState.COMMIT;
        } catch (RuntimeException e) {
            log.error("删除文档记录失败，撤回消息: documentId={}", documentId, e);
            return RocketMQLocalTransactionState.ROLLBACK;
        }
    }

    // Broker 没收到提交或回滚时（比如后端刚好重启）回来查：记录不在了，说明删除已经提交。
    @Override
    public RocketMQLocalTransactionState checkLocalTransaction(Message message) {
        if (documentMapper.selectById(documentId(message)) == null) {
            return RocketMQLocalTransactionState.COMMIT;
        }
        // 可能还在删，不能直接回滚。Broker 过一会儿再查，查满 15 次还没删就丢弃这条消息
        return RocketMQLocalTransactionState.UNKNOWN;
    }

    // 文档 id 就是消息的 KEYS，不用解析消息体。
    private String documentId(Message message) {
        return (String) message.getHeaders().get(RocketMQHeaders.PREFIX + RocketMQHeaders.KEYS);
    }
}
