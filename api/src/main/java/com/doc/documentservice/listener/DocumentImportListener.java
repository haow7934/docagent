package com.doc.documentservice.listener;

import com.doc.config.RabbitMQConfig;
import com.doc.documentservice.service.DocumentService;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.Map;

/**
 * 上传的 Markdown 文件在这里建成文档。消息由 {@link DocumentService#createFromFile} 发出。
 */
@Component
public class DocumentImportListener {

    @Autowired
    private DocumentService documentService;

    @RabbitListener(queues = RabbitMQConfig.FILE_PROCESS_QUEUE)
    public void onFileProcess(Map<String, Object> message) {
        documentService.importFile((String) message.get("documentId"));
    }
}
