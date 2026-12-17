package com.doc.document.service;

import com.doc.common.exception.BusinessException;
import com.doc.common.mq.RocketMqSender;
import com.doc.document.client.CollabClient;
import com.doc.document.dto.DocumentCreateDTO;
import com.doc.document.dto.DocumentUpdateDTO;
import com.doc.document.entity.Document;
import com.doc.document.entity.DocumentVersion;
import com.doc.document.mapper.DocumentMapper;
import com.doc.document.mapper.DocumentVersionMapper;
import com.doc.document.mq.DocumentDeleteMessage;
import com.doc.document.mq.DocumentImportMessage;
import com.doc.document.mq.DocumentMessageProducer;
import com.doc.document.mq.DocumentMqConstants;
import com.doc.document.vo.DocumentMarkdown;
import com.doc.document.vo.DocumentVO;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import org.apache.rocketmq.client.producer.LocalTransactionState;
import org.apache.rocketmq.client.producer.SendResult;
import org.apache.rocketmq.client.producer.SendStatus;
import org.apache.rocketmq.client.producer.TransactionSendResult;
import org.apache.rocketmq.spring.core.RocketMQTemplate;
import org.apache.rocketmq.spring.support.RocketMQHeaders;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessagingException;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionTemplate;

import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doCallRealMethod;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class DocumentServiceTest {

    private DocumentMapper documentMapper;
    private DocumentVersionMapper documentVersionMapper;
    private DocumentContentService documentContentService;
    private DocumentAccessService documentAccessService;
    private RocketMQTemplate rocketMQTemplate;
    private CollabClient collab;
    private DocumentService documentService;

    @BeforeEach
    void setUp() {
        documentMapper = mock(DocumentMapper.class);
        documentVersionMapper = mock(DocumentVersionMapper.class);
        documentContentService = mock(DocumentContentService.class);
        documentAccessService = mock(DocumentAccessService.class);
        rocketMQTemplate = mock(RocketMQTemplate.class);
        collab = mock(CollabClient.class);
        when(collab.convert(any())).thenReturn(new byte[]{9, 9});

        TransactionTemplate transactionTemplate = mock(TransactionTemplate.class);
        when(transactionTemplate.execute(any())).thenAnswer(invocation ->
                invocation.getArgument(0, TransactionCallback.class).doInTransaction(null));
        doCallRealMethod().when(transactionTemplate).executeWithoutResult(any());

        documentService = new DocumentService();
        ReflectionTestUtils.setField(documentService, "documentMapper", documentMapper);
        ReflectionTestUtils.setField(documentService, "documentVersionMapper", documentVersionMapper);
        ReflectionTestUtils.setField(documentService, "documentContentService", documentContentService);
        ReflectionTestUtils.setField(documentService, "documentAccessService", documentAccessService);
        ReflectionTestUtils.setField(documentService, "documentMessageProducer",
                new DocumentMessageProducer(new RocketMqSender(rocketMQTemplate)));
        ReflectionTestUtils.setField(documentService, "collab", collab);
        ReflectionTestUtils.setField(documentService, "transactionTemplate", transactionTemplate);
        ReflectionTestUtils.setField(documentService, "objectMapper", new ObjectMapper());
    }

    @Test
    void createStoresDocumentInUserBucketAndGrantsOwnerAccess() {
        when(documentContentService.getBucketName(7L)).thenReturn("user-7");
        when(documentContentService.getObjectName("doc-1")).thenReturn("document-content/doc-1.md");
        doAnswer(invocation -> {
            Document document = invocation.getArgument(0);
            document.setId("doc-1");
            return 1;
        }).when(documentMapper).insert(any(Document.class));

        DocumentCreateDTO dto = new DocumentCreateDTO();
        dto.setTitle("计划");
        dto.setCategory("work");
        dto.setTags(List.of("q2"));

        DocumentVO vo = documentService.create(dto, 7L);

        ArgumentCaptor<Document> inserted = ArgumentCaptor.forClass(Document.class);
        verify(documentMapper).insert(inserted.capture());
        assertThat(inserted.getValue().getBucketName()).isEqualTo("user-7");
        verify(documentMapper, atLeastOnce()).updateById(any(Document.class));
        verify(documentAccessService).grantOwnerAccess("doc-1", "user-7", 7L);
        assertThat(vo.getBucketName()).isEqualTo("user-7");
        assertThat(vo.getObjectName()).isEqualTo("document-content/doc-1.md");
        // 协同状态跟正文一起落，不再等第一次打开编辑器
        verify(documentContentService).saveYdocState("doc-1", "user-7", new byte[]{9, 9});
    }

    // 上传的 md 存成文档的正文、建记录、发导入消息，建协同状态不在请求里做。
    @Test
    void uploadStoresTheMarkdownAsContentAndQueuesTheImport() {
        when(documentContentService.getBucketName(7L)).thenReturn("user-7");
        doAnswer(invocation -> {
            invocation.getArgument(0, Document.class).setId("doc-9");
            return 1;
        }).when(documentMapper).insert(any(Document.class));
        importMessageGets(SendStatus.SEND_OK);

        DocumentVO vo = documentService.createFromFile(markdownUpload(), "work", 7L);

        assertThat(vo.getTitle()).isEqualTo("笔记");
        assertThat(vo.getStatus()).isEqualTo(Document.STATUS_PROCESSING);
        verify(documentContentService).saveContent("doc-9", "user-7", "# 标题\n\n正文");
        ArgumentCaptor<Message<?>> sent = ArgumentCaptor.captor();
        verify(rocketMQTemplate).syncSend(eq(DocumentMqConstants.IMPORT_TOPIC), sent.capture());
        assertThat(sent.getValue().getPayload()).isEqualTo(new DocumentImportMessage("doc-9"));
        assertThat(sent.getValue().getHeaders()).containsEntry(RocketMQHeaders.KEYS, "doc-9");
        verify(collab, never()).convert(any());
    }

    // 消息发不出去，或者 Broker 没确认存好，都算提交失败，不留下一篇永远停在导入中的文档。
    @Test
    void queueFailureLeavesNoDocumentAndNoContent() {
        when(documentContentService.getBucketName(7L)).thenReturn("user-7");
        doAnswer(invocation -> {
            invocation.getArgument(0, Document.class).setId("doc-10");
            return 1;
        }).when(documentMapper).insert(any(Document.class));

        when(rocketMQTemplate.syncSend(any(String.class), any(Message.class)))
                .thenThrow(new MessagingException("connect to broker failed"));
        assertThatThrownBy(() -> documentService.createFromFile(markdownUpload(), "work", 7L))
                .isInstanceOf(BusinessException.class);

        importMessageGets(SendStatus.FLUSH_DISK_TIMEOUT);
        assertThatThrownBy(() -> documentService.createFromFile(markdownUpload(), "work", 7L))
                .isInstanceOf(BusinessException.class);

        verify(documentContentService, times(2)).deleteContent("doc-10", "user-7");
        verify(documentMapper, times(2)).deleteById("doc-10");
    }

    private void importMessageGets(SendStatus status) {
        SendResult result = new SendResult();
        result.setSendStatus(status);
        doReturn(result).when(rocketMQTemplate).syncSend(any(String.class), any(Message.class));
    }

    @Test
    void importBuildsTheDocumentAndMarksItActive() {
        Document document = importing("doc-9");
        when(documentMapper.selectById("doc-9")).thenReturn(document);
        when(documentContentService.getContent("doc-9", "owner-bucket")).thenReturn("# 标题\n\n正文");

        documentService.importFile("doc-9");

        verify(documentContentService).saveYdocState("doc-9", "owner-bucket", new byte[]{9, 9});
        verify(collab).convert("# 标题\n\n正文");
        verify(documentVersionMapper).insert(any(DocumentVersion.class));
        assertThat(document.getStatus()).isEqualTo(Document.STATUS_ACTIVE);
    }

    // 导入出错要抛出去，RocketMQ 才会重试；这时文档还是导入中。
    @Test
    void importFailureIsThrownSoTheMessageIsRetried() {
        Document document = importing("doc-10");
        when(documentMapper.selectById("doc-10")).thenReturn(document);
        when(documentContentService.getContent("doc-10", "owner-bucket")).thenReturn("正文");
        when(collab.convert(any())).thenThrow(new BusinessException("协同服务不可达"));

        assertThatThrownBy(() -> documentService.importFile("doc-10")).hasMessage("协同服务不可达");

        assertThat(document.getStatus()).isEqualTo(Document.STATUS_PROCESSING);
        verify(documentMapper, never()).updateById(any(Document.class));
    }

    // 重试用完后不删文档也不删正文：用户要在列表里看到导入失败。
    @Test
    void whenRetriesRunOutTheDocumentIsKeptAsFailed() {
        Document document = importing("doc-10");
        when(documentMapper.selectById("doc-10")).thenReturn(document);

        documentService.markImportFailed("doc-10");

        assertThat(document.getStatus()).isEqualTo(Document.STATUS_FAILED);
        assertThat(document.getSummary()).contains("导入失败");
        verify(documentMapper).updateById(document);
        verify(documentMapper, never()).deleteById(any(String.class));
        verify(documentContentService, never()).deleteContent(any(), any());
    }

    // 同一条消息可能收到多次：文档可能已经导入完、或者已经被删了。
    @Test
    void importIgnoresDocumentsThatAreNoLongerWaitingForIt() {
        when(documentMapper.selectById("doc-11")).thenReturn(document("doc-11", 1L, "owner-bucket", "x"));

        documentService.importFile("doc-11");
        documentService.importFile("gone");
        documentService.markImportFailed("doc-11");
        documentService.markImportFailed("gone");

        verify(documentContentService, never()).getContent(any(), any());
        verify(documentMapper, never()).updateById(any(Document.class));
    }

    // 还在导入的文档没有协同状态，协同服务不能把它当空文档打开。
    @Test
    void collabServerCannotOpenADocumentStillImporting() {
        when(documentMapper.selectById("doc-9")).thenReturn(importing("doc-9"));

        assertThatThrownBy(() -> documentService.getYdocState("doc-9"))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("正在导入");
        assertThatThrownBy(() -> documentService.readContent("doc-9", 1L))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("正在导入");
        verify(documentContentService, never()).getYdocState(any(), any());
        verify(collab, never()).read(any());
    }

    private Document importing(String id) {
        Document document = document(id, 1L, "owner-bucket", "document-content/" + id + ".md");
        document.setStatus(Document.STATUS_PROCESSING);
        return document;
    }

    @Test
    void uploadRefusesAnythingButMarkdown() {
        MockMultipartFile docx = new MockMultipartFile("file", "报告.docx", null, new byte[]{1});

        assertThatThrownBy(() -> documentService.createFromFile(docx, "work", 7L))
                .isInstanceOf(BusinessException.class);

        verify(documentMapper, never()).insert(any(Document.class));
    }

    // 新建文档是同步建内容的：协同状态建不出来，这篇文档就不该留下。
    @Test
    void createLeavesNoDocumentWhenCollabStateCannotBeBuilt() {
        when(documentContentService.getBucketName(7L)).thenReturn("user-7");
        when(collab.convert(any())).thenThrow(new BusinessException("协同服务不可达"));
        doAnswer(invocation -> {
            invocation.getArgument(0, Document.class).setId("doc-12");
            return 1;
        }).when(documentMapper).insert(any(Document.class));

        DocumentCreateDTO dto = new DocumentCreateDTO();
        dto.setTitle("计划");
        assertThatThrownBy(() -> documentService.create(dto, 7L)).isInstanceOf(BusinessException.class);

        verify(documentMapper).deleteById("doc-12");
    }

    private MockMultipartFile markdownUpload() {
        return new MockMultipartFile("file", "笔记.md", null,
                "# 标题\n\n正文".getBytes(StandardCharsets.UTF_8));
    }

    @Test
    void readingTheTitleChecksAccessWithoutFetchingContent() {
        Document document = document("doc-2", 1L, "team-bucket", "document-content/doc-2.txt");
        when(documentMapper.selectById("doc-2")).thenReturn(document);

        assertThat(documentService.getAccessibleTitle("doc-2", 2L)).isEqualTo("doc");

        verify(documentAccessService).assertCanRead(document, 2L);
        verify(documentContentService, never()).getContent(any(), any());
    }

    @Test
    void collaboratorReadsContentFromDocumentBucket() {
        Document document = document("doc-2", 1L, "team-bucket", "document-content/doc-2.txt");
        when(documentMapper.selectById("doc-2")).thenReturn(document);
        doNothing().when(documentAccessService).assertCanRead(document, 2L);
        when(documentContentService.getContent("doc-2", "team-bucket")).thenReturn("shared text");

        DocumentVO vo = documentService.getById("doc-2", 2L);

        verify(documentAccessService).assertCanRead(document, 2L);
        verify(documentContentService).getContent("doc-2", "team-bucket");
        assertThat(vo.getContent()).isEqualTo("shared text");
        assertThat(vo.getBucketName()).isEqualTo("team-bucket");
    }

    @Test
    void theDocumentSaysWhetherTheReaderCanEditIt() {
        Document document = document("doc-2", 1L, "team-bucket", "document-content/doc-2.txt");
        when(documentMapper.selectById("doc-2")).thenReturn(document);
        when(documentAccessService.canWrite(document, 2L)).thenReturn(false);
        when(documentAccessService.canWrite(document, 3L)).thenReturn(true);

        assertThat(documentService.getById("doc-2", 2L).getCanEdit()).isFalse();
        assertThat(documentService.getById("doc-2", 3L).getCanEdit()).isTrue();
    }

    @Test
    void grantAccessUsesDocumentBucketAndRequiresOwner() {
        Document document = document("doc-3", 1L, "user-1", "document-content/doc-3.txt");
        when(documentMapper.selectById("doc-3")).thenReturn(document);
        when(documentAccessService.isOwner(document, 1L)).thenReturn(true);

        documentService.grantAccess("doc-3", 2L, "editor", 1L);

        // 权限先改好再断开：编辑器马上就会重连，查到的要是新权限
        InOrder order = inOrder(documentAccessService, collab);
        order.verify(documentAccessService).grantAccess("doc-3", "user-1", 2L, "editor");
        order.verify(collab).disconnect("doc-3");
    }

    @Test
    void onlyTheOwnerManagesCollaborators() {
        Document document = document("doc-3", 1L, "user-1", "document-content/doc-3.txt");
        when(documentMapper.selectById("doc-3")).thenReturn(document);

        assertThatThrownBy(() -> documentService.grantAccess("doc-3", 3L, "viewer", 2L))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> documentService.revokeAccess("doc-3", 3L, 2L))
                .isInstanceOf(BusinessException.class);
        verify(documentAccessService, never()).grantAccess(any(), any(), any(), any());
        verify(documentAccessService, never()).revokeAccess(any(), any());
        verify(collab, never()).disconnect(any());
    }

    @Test
    void theOwnerCannotBeRemovedOrDowngraded() {
        Document document = document("doc-3", 1L, "user-1", "document-content/doc-3.txt");
        when(documentMapper.selectById("doc-3")).thenReturn(document);
        when(documentAccessService.isOwner(document, 1L)).thenReturn(true);

        assertThatThrownBy(() -> documentService.revokeAccess("doc-3", 1L, 1L))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> documentService.grantAccess("doc-3", 1L, "viewer", 1L))
                .isInstanceOf(BusinessException.class);

        documentService.revokeAccess("doc-3", 2L, 1L);
        InOrder order = inOrder(documentAccessService, collab);
        order.verify(documentAccessService).revokeAccess("doc-3", 2L);
        order.verify(collab).disconnect("doc-3");
    }

    @Test
    void collaboratorListNeedsReadAccess() {
        Document document = document("doc-3", 1L, "user-1", "document-content/doc-3.txt");
        when(documentMapper.selectById("doc-3")).thenReturn(document);
        doThrow(new BusinessException("无权访问此文档"))
                .when(documentAccessService).assertCanRead(document, 9L);

        assertThatThrownBy(() -> documentService.listCollaborators("doc-3", 9L))
                .isInstanceOf(BusinessException.class);
        verify(documentAccessService, never()).listCollaborators(any());
    }

    /**
     * 协同服务停止编辑 2 秒后就回存一次。不建版本、不加版本号，否则版本表和版本号都会按打字速度增长；
     * 也不整行写回，否则会盖掉别人同时改的标题。
     */
    @Test
    void autosaveStoresTheContentWithoutAVersion() {
        when(documentMapper.selectById("doc-5"))
                .thenReturn(document("doc-5", 1L, "owner-bucket", "document-content/doc-5.md"));

        assertThat(documentService.saveCollabContent("doc-5", new byte[]{4, 5}, "正在打字")).isTrue();

        verify(documentContentService).saveYdocState("doc-5", "owner-bucket", new byte[]{4, 5});
        verify(documentContentService).saveContent("doc-5", "owner-bucket", "正在打字");
        verify(documentVersionMapper, never()).insert(any(DocumentVersion.class));
        verify(documentMapper, never()).updateById(any(Document.class));
    }

    // 文档删掉之后还开着的编辑器会再回存一次，不能把删掉的内容又存回来。
    @Test
    void autosaveOfADeletedDocumentStoresNothing() {
        assertThat(documentService.saveCollabContent("gone", new byte[]{1}, "正文")).isFalse();

        verify(documentContentService, never()).saveYdocState(any(), any(), any());
        verify(documentContentService, never()).saveContent(any(), any(), any());
    }

    // 协同服务不查用户权限，读之前要在这里查。
    @Test
    void readingTheContentNeedsReadAccess() {
        Document document = document("doc-4", 1L, "owner-bucket", "document-content/doc-4.md");
        when(documentMapper.selectById("doc-4")).thenReturn(document);
        when(collab.read("doc-4")).thenReturn("正文");
        doThrow(new BusinessException("无权访问此文档")).when(documentAccessService).assertCanRead(document, 9L);

        assertThat(documentService.readContent("doc-4", 2L)).isEqualTo(new DocumentMarkdown("doc", "正文"));

        assertThatThrownBy(() -> documentService.readContent("doc-4", 9L)).isInstanceOf(BusinessException.class);
        verify(collab, times(1)).read("doc-4");
    }

    /**
     * 手动保存把版本号加一，用加完的号存这一刻的内容，版本列表里的号和文档的号对得上。
     * 内容读协同服务里的，最后 2 秒还没回存的改动也要在里面。
     */
    @Test
    void manualSaveCreatesTheNextVersionFromWhatTheCollabServerHolds() {
        Document document = document("doc-6", 1L, "owner-bucket", "document-content/doc-6.md");
        when(documentMapper.selectById("doc-6")).thenReturn(document);
        when(collab.read("doc-6")).thenReturn("# 刚打完的字");

        DocumentUpdateDTO dto = new DocumentUpdateDTO();
        dto.setTitle("新标题");

        DocumentVO vo = documentService.update("doc-6", dto, 1L);

        ArgumentCaptor<DocumentVersion> saved = ArgumentCaptor.forClass(DocumentVersion.class);
        InOrder order = inOrder(documentContentService, documentVersionMapper);
        order.verify(documentContentService).saveVersionContent(
                eq("doc-6"), any(String.class), eq("owner-bucket"), eq("# 刚打完的字"));
        order.verify(documentVersionMapper).insert(saved.capture());
        assertThat(saved.getValue().getId()).isNotBlank();
        assertThat(saved.getValue().getVersionNumber()).isEqualTo(2);
        assertThat(vo.getVersion()).isEqualTo(2);
        assertThat(vo.getTitle()).isEqualTo("新标题");
        verify(documentContentService).saveVersionContent("doc-6", saved.getValue().getId(), "owner-bucket", "# 刚打完的字");
        verify(documentContentService, never()).getContent(any(String.class), any(String.class));
    }

    // 版本正文写不进对象存储时不留版本记录，不会有一条读不出正文的版本。
    @Test
    void noVersionRecordWhenItsContentCannotBeStored() {
        Document document = document("doc-11", 1L, "owner-bucket", "document-content/doc-11.md");
        when(documentMapper.selectById("doc-11")).thenReturn(document);
        doThrow(new BusinessException("版本正文保存失败: timeout")).when(documentContentService)
                .saveVersionContent(eq("doc-11"), any(String.class), eq("owner-bucket"), eq("新内容"));
        when(collab.read("doc-11")).thenReturn("新内容");

        assertThatThrownBy(() -> documentService.update("doc-11", new DocumentUpdateDTO(), 1L))
                .isInstanceOf(BusinessException.class);
        verify(documentVersionMapper, never()).insert(any(DocumentVersion.class));
    }

    @Test
    void ydocStateIsReadFromTheDocumentsOwnBucket() {
        Document document = document("doc-7", 1L, "team-bucket", "document-content/doc-7.md");
        when(documentMapper.selectById("doc-7")).thenReturn(document);
        when(documentContentService.getYdocState("doc-7", "team-bucket")).thenReturn(new byte[]{1, 2, 3});

        assertThat(documentService.getYdocState("doc-7")).containsExactly(1, 2, 3);
    }

    // 恢复经协同服务替换正文；恢复前的内容以协同服务里的为准，存成下一个版本，版本号只加一。
    @Test
    void restoreWritesThroughTheCollabServerAndKeepsWhatItReplaced() {
        Document document = document("doc-7", 1L, "owner-bucket", "document-content/doc-7.md");
        document.setVersion(5);
        when(documentMapper.selectById("doc-7")).thenReturn(document);
        when(documentVersionMapper.selectByDocumentIdAndVersion("doc-7", 1)).thenReturn(version("原标题"));
        when(documentContentService.getVersionContent("doc-7", "ver-1", "owner-bucket")).thenReturn("# 原文");
        when(collab.overwrite("doc-7", "# 原文")).thenReturn("# 恢复前");

        DocumentVO restored = documentService.restoreVersion("doc-7", 1, 1L);

        ArgumentCaptor<DocumentVersion> saved = ArgumentCaptor.forClass(DocumentVersion.class);
        verify(documentVersionMapper).insert(saved.capture());
        verify(documentContentService).saveVersionContent("doc-7", saved.getValue().getId(), "owner-bucket", "# 恢复前");
        assertThat(saved.getValue().getVersionNumber()).isEqualTo(6);
        assertThat(saved.getValue().getChangeLog()).isEqualTo("恢复版本 1 之前的内容");
        verify(documentContentService, never()).saveContent(any(String.class), any(String.class), any(String.class));
        assertThat(restored.getTitle()).isEqualTo("原标题");
        assertThat(restored.getContent()).isEqualTo("# 原文");
        assertThat(restored.getVersion()).isEqualTo(6);
    }

    // 协同服务写不进去就什么都不记：不留恢复前的版本，元数据也不动。
    @Test
    void restoreChangesNothingWhenTheCollabServerRefuses() {
        Document document = document("doc-8", 1L, "owner-bucket", "document-content/doc-8.md");
        when(documentMapper.selectById("doc-8")).thenReturn(document);
        when(documentVersionMapper.selectByDocumentIdAndVersion("doc-8", 1)).thenReturn(version("原标题"));
        when(documentContentService.getVersionContent("doc-8", "ver-1", "owner-bucket")).thenReturn("# 原文");
        when(collab.overwrite("doc-8", "# 原文")).thenThrow(new BusinessException("协同服务写入失败: forbidden"));

        assertThatThrownBy(() -> documentService.restoreVersion("doc-8", 1, 1L))
                .isInstanceOf(BusinessException.class);
        verify(documentVersionMapper, never()).insert(any(DocumentVersion.class));
        verify(documentMapper, never()).updateById(any(Document.class));
    }

    // 删除发一条事务消息，带上清理存储要用的桶名；记录删掉之后才断开编辑器。
    @Test
    void deleteSendsATransactionalMessageThenDisconnectsEditors() {
        Document document = document("doc-9", 1L, "owner-bucket", "document-content/doc-9.md");
        when(documentMapper.selectById("doc-9")).thenReturn(document);
        when(documentAccessService.isOwner(document, 1L)).thenReturn(true);
        deleteTransactionEndsWith(LocalTransactionState.COMMIT_MESSAGE);

        documentService.delete("doc-9", 1L);

        ArgumentCaptor<Message<?>> sent = ArgumentCaptor.captor();
        InOrder order = inOrder(rocketMQTemplate, collab);
        order.verify(rocketMQTemplate).sendMessageInTransaction(
                eq(DocumentMqConstants.DELETE_TOPIC), sent.capture(), any());
        order.verify(collab).disconnect("doc-9");
        assertThat(sent.getValue().getPayload()).isEqualTo(new DocumentDeleteMessage("doc-9", "owner-bucket"));
        assertThat(sent.getValue().getHeaders()).containsEntry(RocketMQHeaders.KEYS, "doc-9");
        // 存储由消费者在后台清理，请求里不碰
        verify(documentContentService, never()).deleteContent(any(), any());
    }

    // 文档记录、版本和授权一起删。
    @Test
    void deletingTheRecordsCoversEverythingTheDocumentOwns() {
        documentService.deleteRecords("doc-9");

        verify(documentVersionMapper).delete(any(QueryWrapper.class));
        verify(documentAccessService).revokeAll("doc-9");
        verify(documentMapper).deleteById("doc-9");
    }

    private void deleteTransactionEndsWith(LocalTransactionState state) {
        TransactionSendResult result = new TransactionSendResult();
        result.setLocalTransactionState(state);
        when(rocketMQTemplate.sendMessageInTransaction(any(), any(), any())).thenReturn(result);
    }

    // 协作者有写权限也删不了别人的文档：删了找不回。
    @Test
    void onlyTheOwnerCanDelete() {
        Document document = document("doc-11", 1L, "owner-bucket", "document-content/doc-11.md");
        when(documentMapper.selectById("doc-11")).thenReturn(document);

        assertThatThrownBy(() -> documentService.delete("doc-11", 2L))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("所有者");
        verify(rocketMQTemplate, never()).sendMessageInTransaction(any(), any(), any());
    }

    // 已经不在的文档再删一次什么都不做：Agent 恢复出来的 run 会重放删除。
    @Test
    void deletingADocumentThatIsAlreadyGoneDoesNothing() {
        documentService.delete("doc-gone", 1L);

        verify(rocketMQTemplate, never()).sendMessageInTransaction(any(), any(), any());
    }

    // 记录没删成（消息撤回）或者消息发不出去，都要告诉用户删除失败，编辑器不断开。
    @Test
    void deleteFailsWhenTheTransactionDoesNotCommit() {
        Document document = document("doc-10", 1L, "owner-bucket", "document-content/doc-10.md");
        when(documentMapper.selectById("doc-10")).thenReturn(document);
        when(documentAccessService.isOwner(document, 1L)).thenReturn(true);

        deleteTransactionEndsWith(LocalTransactionState.ROLLBACK_MESSAGE);
        assertThatThrownBy(() -> documentService.delete("doc-10", 1L)).hasMessageContaining("文档删除失败");

        when(rocketMQTemplate.sendMessageInTransaction(any(), any(), any()))
                .thenThrow(new MessagingException("connect to broker failed"));
        assertThatThrownBy(() -> documentService.delete("doc-10", 1L)).hasMessageContaining("文档删除失败");

        verify(collab, never()).disconnect(any());
    }

    @Test
    void listingAndSearchingReturnMetadataWithoutLoadingContent() {
        Document doc = document("doc-1", 1L, "user-1", "document-content/doc-1.md");
        when(documentMapper.selectAccessibleByUserId(1L)).thenReturn(List.of(doc));
        when(documentMapper.searchAccessible(1L, "doc")).thenReturn(List.of(doc));

        List<DocumentVO> listed = documentService.getByUserId(1L);
        assertThat(listed).singleElement().satisfies(vo -> {
            assertThat(vo.getId()).isEqualTo("doc-1");
            assertThat(vo.getTitle()).isEqualTo("doc");
            assertThat(vo.getContent()).isNull();
        });
        assertThat(documentService.search("doc", 1L)).isEqualTo(listed);
        verify(documentContentService, never()).getContent(any(), any());
    }

    private DocumentVersion version(String title) {
        DocumentVersion version = new DocumentVersion();
        version.setId("ver-1");
        version.setVersionNumber(1);
        version.setTitle(title);
        return version;
    }

    private Document document(String id, Long userId, String bucketName, String objectName) {
        Document document = new Document();
        document.setId(id);
        document.setTitle("doc");
        document.setUserId(userId);
        document.setBucketName(bucketName);
        document.setObjectName(objectName);
        document.setStatus("active");
        document.setVersion(1);
        document.setTags("[]");
        return document;
    }
}
