package com.doc.config;

import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.TopicExchange;
import org.springframework.amqp.rabbit.connection.ConnectionFactory;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.amqp.support.converter.Jackson2JsonMessageConverter;
import org.springframework.amqp.support.converter.MessageConverter;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 文件相关的消息走 topic 交换机 file.exchange，按路由键分到四个队列；消息体是 JSON。
 */
@Configuration
public class RabbitMQConfig {

    public static final String FILE_EXCHANGE = "file.exchange";

    public static final String FILE_UPLOAD_QUEUE = "file.upload.queue";
    public static final String FILE_DOWNLOAD_QUEUE = "file.download.queue";
    public static final String FILE_PROCESS_QUEUE = "file.process.queue";
    public static final String FILE_DELETE_QUEUE = "file.delete.queue";

    public static final String FILE_UPLOAD_ROUTING_KEY = "file.upload";
    public static final String FILE_DOWNLOAD_ROUTING_KEY = "file.download";
    public static final String FILE_PROCESS_ROUTING_KEY = "file.process";
    public static final String FILE_DELETE_ROUTING_KEY = "file.delete";

    @Bean
    public TopicExchange fileExchange() {
        return new TopicExchange(FILE_EXCHANGE);
    }

    @Bean
    public Queue fileUploadQueue() {
        return new Queue(FILE_UPLOAD_QUEUE);
    }

    @Bean
    public Queue fileDownloadQueue() {
        return new Queue(FILE_DOWNLOAD_QUEUE);
    }

    @Bean
    public Queue fileProcessQueue() {
        return new Queue(FILE_PROCESS_QUEUE);
    }

    @Bean
    public Queue fileDeleteQueue() {
        return new Queue(FILE_DELETE_QUEUE);
    }

    @Bean
    public Binding fileUploadBinding() {
        return BindingBuilder.bind(fileUploadQueue()).to(fileExchange()).with(FILE_UPLOAD_ROUTING_KEY);
    }

    @Bean
    public Binding fileDownloadBinding() {
        return BindingBuilder.bind(fileDownloadQueue()).to(fileExchange()).with(FILE_DOWNLOAD_ROUTING_KEY);
    }

    @Bean
    public Binding fileProcessBinding() {
        return BindingBuilder.bind(fileProcessQueue()).to(fileExchange()).with(FILE_PROCESS_ROUTING_KEY);
    }

    @Bean
    public Binding fileDeleteBinding() {
        return BindingBuilder.bind(fileDeleteQueue()).to(fileExchange()).with(FILE_DELETE_ROUTING_KEY);
    }

    @Bean
    public MessageConverter jsonMessageConverter() {
        return new Jackson2JsonMessageConverter();
    }

    @Bean
    public RabbitTemplate rabbitTemplate(ConnectionFactory connectionFactory) {
        RabbitTemplate template = new RabbitTemplate(connectionFactory);
        template.setMessageConverter(jsonMessageConverter());
        return template;
    }
}
