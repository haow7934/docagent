package com.doc.common.mq;

import lombok.RequiredArgsConstructor;
import org.apache.rocketmq.client.producer.LocalTransactionState;
import org.apache.rocketmq.client.producer.SendResult;
import org.apache.rocketmq.client.producer.SendStatus;
import org.apache.rocketmq.client.producer.TransactionSendResult;
import org.apache.rocketmq.spring.core.RocketMQTemplate;
import org.apache.rocketmq.spring.support.RocketMQHeaders;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessagingException;
import org.springframework.messaging.support.MessageBuilder;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class RocketMqSender {

    private final RocketMQTemplate rocketMQTemplate;

    // 同步发送，未收到成功确认时交给调用方处理。
    public <T> void send(String topic, String key, T payload) {
        SendResult result = rocketMQTemplate.syncSend(topic, withKey(payload, key));
        if (result.getSendStatus() != SendStatus.SEND_OK) {
            throw new MessagingException("消息未确认送达: " + result.getSendStatus());
        }
    }

    // 本地事务回滚或状态未知时，调用方不能继续执行依赖提交成功的操作。
    public <T> void sendInTransaction(String topic, String key, T payload) {
        TransactionSendResult result = rocketMQTemplate.sendMessageInTransaction(
                topic, withKey(payload, key), null);
        if (result.getLocalTransactionState() != LocalTransactionState.COMMIT_MESSAGE) {
            throw new MessagingException("本地事务未确认提交: " + result.getLocalTransactionState());
        }
    }

    private <T> Message<T> withKey(T payload, String key) {
        return MessageBuilder.withPayload(payload).setHeader(RocketMQHeaders.KEYS, key).build();
    }
}
