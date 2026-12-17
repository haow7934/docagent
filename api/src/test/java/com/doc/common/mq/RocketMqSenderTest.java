package com.doc.common.mq;

import org.apache.rocketmq.client.producer.LocalTransactionState;
import org.apache.rocketmq.client.producer.SendResult;
import org.apache.rocketmq.client.producer.SendStatus;
import org.apache.rocketmq.client.producer.TransactionSendResult;
import org.apache.rocketmq.spring.core.RocketMQTemplate;
import org.apache.rocketmq.spring.support.RocketMQHeaders;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessagingException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class RocketMqSenderTest {

    private final RocketMQTemplate template = mock(RocketMQTemplate.class);
    private final RocketMqSender sender = new RocketMqSender(template);

    @Test
    void sendsTheCallersTopicKeyAndPayload() {
        ArgumentCaptor<Message<?>> sent = ArgumentCaptor.captor();
        SendResult result = new SendResult();
        result.setSendStatus(SendStatus.SEND_OK);
        when(template.syncSend(eq("test-topic"), sent.capture())).thenReturn(result);

        sender.send("test-topic", "item-42", "payload");

        assertThat(sent.getValue().getHeaders()).containsEntry(RocketMQHeaders.KEYS, "item-42");
        assertThat(sent.getValue().getPayload()).isEqualTo("payload");
    }

    @Test
    void unknownTransactionStateDoesNotCountAsSuccess() {
        TransactionSendResult result = new TransactionSendResult();
        result.setLocalTransactionState(LocalTransactionState.UNKNOW);
        when(template.sendMessageInTransaction(eq("test-topic"), any(Message.class), isNull()))
                .thenReturn(result);

        assertThatThrownBy(() -> sender.sendInTransaction("test-topic", "item-42", "payload"))
                .isInstanceOf(MessagingException.class);
    }
}
