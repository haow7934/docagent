package com.doc.document.mq;

import com.doc.document.entity.Document;
import com.doc.document.mapper.DocumentMapper;
import com.doc.document.service.DocumentService;
import org.apache.rocketmq.spring.core.RocketMQLocalTransactionState;
import org.apache.rocketmq.spring.support.RocketMQHeaders;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.messaging.Message;
import org.springframework.messaging.support.MessageBuilder;
import org.springframework.test.util.ReflectionTestUtils;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class DocumentDeleteTransactionListenerTest {

    private final DocumentService documentService = mock(DocumentService.class);
    private final DocumentMapper documentMapper = mock(DocumentMapper.class);
    private final DocumentDeleteTransactionListener listener = new DocumentDeleteTransactionListener();

    // starter 转给监听器的消息，KEYS 带 rocketmq_ 前缀
    private final Message<byte[]> message = MessageBuilder.withPayload(new byte[0])
            .setHeader(RocketMQHeaders.PREFIX + RocketMQHeaders.KEYS, "doc-1").build();

    @BeforeEach
    void inject() {
        ReflectionTestUtils.setField(listener, "documentService", documentService);
        ReflectionTestUtils.setField(listener, "documentMapper", documentMapper);
    }

    @Test
    void commitsOnceTheRecordsAreDeleted() {
        assertThat(listener.executeLocalTransaction(message, null)).isEqualTo(RocketMQLocalTransactionState.COMMIT);

        verify(documentService).deleteRecords("doc-1");
    }

    // 记录没删掉，消息要撤回，否则消费者会把还在用的文档的存储清掉。
    @Test
    void rollsBackWhenTheRecordsCannotBeDeleted() {
        doThrow(new RuntimeException("数据库不可用")).when(documentService).deleteRecords("doc-1");

        assertThat(listener.executeLocalTransaction(message, null)).isEqualTo(RocketMQLocalTransactionState.ROLLBACK);
    }

    @Test
    void theBrokerChecksWhetherTheRecordIsGone() {
        assertThat(listener.checkLocalTransaction(message)).isEqualTo(RocketMQLocalTransactionState.COMMIT);

        when(documentMapper.selectById("doc-1")).thenReturn(new Document());
        assertThat(listener.checkLocalTransaction(message)).isEqualTo(RocketMQLocalTransactionState.UNKNOWN);
    }
}
