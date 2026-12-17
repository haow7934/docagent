package com.doc.document.service;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.doc.common.exception.BusinessException;
import com.doc.document.client.CollabClient;
import com.doc.document.dto.DocumentCreateDTO;
import com.doc.document.dto.DocumentUpdateDTO;
import com.doc.document.entity.Document;
import com.doc.document.entity.DocumentVersion;
import com.doc.document.mapper.DocumentMapper;
import com.doc.document.mapper.DocumentVersionMapper;
import com.doc.document.mq.DocumentMessageProducer;
import com.doc.document.util.DocumentParserUtil;
import com.doc.document.vo.CollaboratorVO;
import com.doc.document.vo.DocumentMarkdown;
import com.doc.document.vo.DocumentStatsVO;
import com.doc.document.vo.DocumentVO;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.stream.Collectors;

// 管理文档、协同、授权和版本。正文保存在 MinIO，元数据与引用保存在 MySQL。
@Service
public class DocumentService {

    private static final Logger log = LoggerFactory.getLogger(DocumentService.class);

    // 中文的弯引号写成转义：直接打出来很容易被输入法或编辑器换成英文直引号
    private static final String PUNCTUATIONS =
            "，。！？；：、“”‘’（）《》【】…—·" + ",.!?;:\"'()[]{}<>";

    @Autowired
    private DocumentMapper documentMapper;

    @Autowired
    private DocumentVersionMapper documentVersionMapper;

    @Autowired
    private DocumentContentService documentContentService;

    @Autowired
    private DocumentAccessService documentAccessService;

    @Autowired
    private DocumentMessageProducer documentMessageProducer;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private CollabClient collab;

    @Autowired
    private TransactionTemplate transactionTemplate;

    /**
     * 创建文档
     * @param dto 创建文档请求参数
     * @param userId 创建用户ID
     * @return 文档VO
     */
    public DocumentVO create(DocumentCreateDTO dto, Long userId) {
        Document document = insertMetadata(dto.getTitle(), dto.getCategory(), dto.getTags(), userId);
        String markdown = dto.getContent() == null ? "" : dto.getContent();
        try {
            materialize(document, markdown);
        } catch (RuntimeException e) {
            log.error("文档内容落库失败，回滚本次创建: documentId={}", document.getId(), e);
            quietly(() -> documentMapper.deleteById(document.getId()));
            throw e;
        }
        DocumentVO vo = convertToVO(document);
        vo.setContent(markdown);
        return vo;
    }

    /**
     * 上传 Markdown 文件建文档。文档记录和正文存好（状态 processing）就返回，往 RocketMQ 发一条导入消息，
     * 建协同状态由 {@link #importFile} 在后台做，大文件不用让请求一直等着。
     */
    public DocumentVO createFromFile(MultipartFile file, String category, Long userId) {
        String fileName = file.getOriginalFilename();
        if (!DocumentParserUtil.isMarkdownFile(fileName)) {
            throw new BusinessException("只能上传 Markdown 文件（.md）: " + fileName);
        }
        String markdown;
        try {
            markdown = DocumentParserUtil.decodeMarkdown(file.getBytes());
        } catch (IOException e) {
            throw new BusinessException("读取上传的文件失败: " + e.getMessage());
        }
        Document document = insertMetadata(stripExtension(fileName), category, null, userId);
        String bucket = document.getBucketName();
        try {
            // 上传的 md 就是正文，先存成文档自己的正文，协同状态在后台建
            documentContentService.saveContent(document.getId(), bucket, markdown);
            documentMessageProducer.sendImport(document.getId());
        } catch (RuntimeException e) {
            log.error("提交导入任务失败，撤掉文档: documentId={}", document.getId(), e);
            quietly(() -> documentContentService.deleteContent(document.getId(), bucket));
            quietly(() -> documentMapper.deleteById(document.getId()));
            throw new BusinessException("文件上传失败，请稍后重试");
        }
        return convertToVO(document);
    }

    /**
     * 导入消息的消费者调用：读出正文、建协同状态，成功后状态改成 active。
     * 失败时抛出异常，由 RocketMQ 重试。
     */
    public void importFile(String documentId) {
        Document document = documentMapper.selectById(documentId);
        // 同一条消息可能收到多次：文档已经被删掉，或者已经处理过，就不再处理
        if (document == null || !Document.STATUS_PROCESSING.equals(document.getStatus())) {
            return;
        }
        materialize(document, documentContentService.getContent(documentId, document.getBucketName()));
    }

    // 导入重试用完后，死信消息的消费者调用：状态改成 failed。
    public void markImportFailed(String documentId) {
        Document document = documentMapper.selectById(documentId);
        if (document == null || !Document.STATUS_PROCESSING.equals(document.getStatus())) {
            return;
        }
        // 文档和上传的正文都留着：用户在列表里能看到失败，再自己删掉
        log.error("文档导入失败，重试已用完: documentId={}", documentId);
        document.setStatus(Document.STATUS_FAILED);
        document.setSummary("导入失败，请删除后重新上传");
        documentMapper.updateById(document);
    }

    // 用 TransactionTemplate 而不是 @Transactional：本类内部直接调，走不到 Spring 代理，
    // 注解会被静默忽略。后面那步换协同状态是跨服务 HTTP，必须留在事务外面。
    private Document insertMetadata(String title, String category, List<String> tags, Long userId) {
        return transactionTemplate.execute(status -> {
            Document document = new Document();
            document.setTitle(title);
            document.setCategory(category == null ? "default" : category);
            document.setTags(convertListToJson(tags));
            document.setUserId(userId);
            document.setBucketName(documentContentService.getBucketName(userId));
            document.setStatus(Document.STATUS_PROCESSING);
            document.setVersion(1);
            document.setCreatedBy(String.valueOf(userId));
            document.setCreateTime(LocalDateTime.now());
            document.setUpdateTime(LocalDateTime.now());

            documentMapper.insert(document);
            document.setObjectName(documentContentService.getObjectName(document.getId()));
            documentMapper.updateById(document);
            documentAccessService.grantOwnerAccess(document.getId(), document.getBucketName(), userId);
            return document;
        });
    }

    // 建协同状态、正文和初始版本，全部建好才把状态改成 active。协同状态是真理源，没有它文档打不开
    private void materialize(Document document, String markdown) {
        String bucket = document.getBucketName();
        documentContentService.saveYdocState(document.getId(), bucket, collab.convert(markdown));
        documentContentService.saveContent(document.getId(), bucket, markdown);
        document.setSummary(DocumentParserUtil.getSummary(markdown, 200));
        // 版本记录和状态一起提交：导入失败重试时，不会多出一条版本记录
        transactionTemplate.executeWithoutResult(status -> {
            saveVersion(document, document.getVersion(), "初始版本", markdown);
            document.setStatus(Document.STATUS_ACTIVE);
            documentMapper.updateById(document);
        });
    }

    private void quietly(Runnable cleanup) {
        try {
            cleanup.run();
        } catch (Exception e) {
            log.warn("回滚失败: {}", e.getMessage());
        }
    }

    private String stripExtension(String fileName) {
        int dot = fileName == null ? -1 : fileName.lastIndexOf('.');
        return dot > 0 ? fileName.substring(0, dot) : "未命名文档";
    }

    // 写权限断言。正文经协同服务修改，它不查用户权限，所以调它之前要先在这里查。
    public void assertCanWrite(String id, Long userId) {
        documentAccessService.assertCanWrite(requireDocument(id), userId);
    }

    // 读文档现在的正文，编辑器里还没回存的改动也在里面。
    public DocumentMarkdown readContent(String id, Long userId) {
        Document document = requireDocument(id);
        documentAccessService.assertCanRead(document, userId);
        assertImported(document);
        return new DocumentMarkdown(document.getTitle(), collab.read(id));
    }

    // 读协同状态，没有则返回 null。不查权限：只给协同服务用，它凭密钥调用。
    public byte[] getYdocState(String id) {
        Document document = requireDocument(id);
        assertImported(document);
        return documentContentService.getYdocState(id, document.getBucketName());
    }

    /**
     * 存下协同服务里的内容，不建历史版本。权限在用户连上协同服务时已经查过。
     * @return 文档已经删除时为 false，什么都没存
     */
    public boolean saveCollabContent(String id, byte[] state, String markdown) {
        Document document = documentMapper.selectById(id);
        if (document == null) {
            return false;
        }
        String bucket = document.getBucketName();
        documentContentService.saveYdocState(id, bucket, state);
        documentContentService.saveContent(id, bucket, markdown);
        // 只改这两列：整行写回的话，会盖掉别人同时改的标题和版本号
        documentMapper.update(null, new UpdateWrapper<Document>()
                .eq("id", id)
                .set("summary", DocumentParserUtil.getSummary(markdown, 200))
                .set("update_time", LocalDateTime.now()));
        return true;
    }

    // 还在导入、或者导入失败的文档没有协同状态。协同服务把它当空文档打开的话，
    // 之后的回存会和后台导入互相覆盖，所以不让它打开
    private void assertImported(Document document) {
        if (Document.STATUS_PROCESSING.equals(document.getStatus())) {
            throw new BusinessException("文档正在导入，请稍后再试");
        }
        if (Document.STATUS_FAILED.equals(document.getStatus())) {
            throw new BusinessException(document.getSummary());
        }
    }

    private Document requireDocument(String id) {
        Document document = documentMapper.selectById(id);
        if (document == null) {
            throw new BusinessException("文档不存在");
        }
        return document;
    }

    /**
     * 手动保存：改标题、分类、标签，把这一刻的正文存成一个新版本
     * @param id 文档ID
     * @param dto 更新文档请求参数
     * @param userId 更新用户ID
     * @return 更新后的文档VO
     */
    @Transactional
    public DocumentVO update(String id, DocumentUpdateDTO dto, Long userId) {
        Document document = requireDocument(id);

        documentAccessService.assertCanWrite(document, userId);

        if (dto.getTitle() != null && !dto.getTitle().isBlank()) {
            document.setTitle(dto.getTitle());
        }
        if (dto.getCategory() != null) {
            document.setCategory(dto.getCategory());
        }
        if (dto.getTags() != null) {
            document.setTags(convertListToJson(dto.getTags()));
        }

        // 版本存的是协同服务里这一刻的内容，最后 2 秒还没回存的改动也在里面
        String content = collab.read(id);
        document.setVersion(document.getVersion() + 1);
        saveVersion(document, document.getVersion(), dto.getChangeLog(), content);
        document.setUpdateTime(LocalDateTime.now());
        documentMapper.updateById(document);
        return convertToVO(document);
    }

    /**
     * 永久删除：正文、协同状态、各版本正文、版本记录和授权一起删掉。
     * 删了找不回，所以只有所有者能删，协作者有写权限也不行。
     *
     * <p>记录当场删，存储里的对象由消费者在后台删。用事务消息发：半消息发出后
     * 由事务监听器删记录，删成功了消费者才收得到。文档已经不在
     * 时直接返回，所以重放无害（Agent 恢复出来的 run 会重放这一步）。</p>
     */
    public void delete(String id, Long userId) {
        Document document = documentMapper.selectById(id);
        if (document == null) {
            return;
        }
        if (!documentAccessService.isOwner(document, userId)) {
            throw new BusinessException("只有文档所有者可以删除");
        }

        documentMessageProducer.sendDelete(id, document.getBucketName());
        collab.disconnect(id);
    }

    // 删除事务消息的监听器调用：在一个事务里删掉文档、版本和授权的数据库记录。
    @Transactional
    public void deleteRecords(String id) {
        documentVersionMapper.delete(new QueryWrapper<DocumentVersion>().eq("document_id", id));
        documentAccessService.revokeAll(id);
        documentMapper.deleteById(id);
    }

    // 不加事务：断开连接后编辑器马上重连，这时新权限必须已经提交
    // 授权用户协作访问文档，已有权限的改成新角色。只有所有者能调，不能改所有者自己。
    public void grantAccess(String id, Long collaboratorUserId, String role, Long operatorUserId) {
        Document document = requireCollaboratorChange(id, collaboratorUserId, operatorUserId);
        documentAccessService.grantAccess(id, document.getBucketName(), collaboratorUserId, role);
        collab.disconnect(id);
    }

    // 取消共享。只有所有者能调，不能移除所有者。
    public void revokeAccess(String id, Long collaboratorUserId, Long operatorUserId) {
        requireCollaboratorChange(id, collaboratorUserId, operatorUserId);
        documentAccessService.revokeAccess(id, collaboratorUserId);
        collab.disconnect(id);
    }

    // 改协作者的前提：操作的人是所有者，被改的不是所有者自己
    private Document requireCollaboratorChange(String id, Long collaboratorUserId, Long operatorUserId) {
        Document document = requireDocument(id);
        if (!documentAccessService.isOwner(document, operatorUserId)) {
            throw new BusinessException("只有文档创建者可以管理协作者");
        }
        if (collaboratorUserId.equals(document.getUserId())) {
            throw new BusinessException("不能修改文档所有者的权限");
        }
        return document;
    }

    // 协作者名单，所有者排第一。能读这篇文档的人都能查。
    public List<CollaboratorVO> listCollaborators(String id, Long userId) {
        Document document = requireDocument(id);
        documentAccessService.assertCanRead(document, userId);
        return documentAccessService.listCollaborators(id);
    }

    // 挂载文档时只需校验读取权限并取标题，不读正文。
    public String getAccessibleTitle(String id, Long userId) {
        Document document = requireDocument(id);
        documentAccessService.assertCanRead(document, userId);
        return document.getTitle();
    }

    /**
     * 根据ID获取文档详情
     * 从MySQL获取元数据，从MinIO获取内容
     * @param id 文档ID
     * @return 文档VO
     */
    public DocumentVO getById(String id, Long userId) {
        Document document = requireDocument(id);
        documentAccessService.assertCanRead(document, userId);
        DocumentVO vo = convertToVO(document);
        vo.setCanEdit(documentAccessService.canWrite(document, userId));

        // 从MinIO获取文档内容
        String content = documentContentService.getContent(id, document.getBucketName());
        vo.setContent(content);

        return vo;
    }

    /**
     * 获取用户的文档列表
     * @param userId 用户ID
     * @return 文档VO列表（不包含内容，如需内容需单独调用getById）
     */
    public List<DocumentVO> getByUserId(Long userId) {
        List<Document> documents = documentMapper.selectAccessibleByUserId(userId);
        return documents.stream().map(this::convertToVO).collect(Collectors.toList());
    }

    /**
     * 按标题搜索文档
     * @param keyword 标题里包含的文字，空串时返回全部
     * @return 文档VO列表（不包含内容，如需内容需单独调用getById）
     */
    public List<DocumentVO> search(String keyword, Long userId) {
        List<Document> documents = documentMapper.searchAccessible(userId, keyword);
        return documents.stream().map(this::convertToVO).collect(Collectors.toList());
    }

    /**
     * 获取文档的所有版本
     * @param documentId 文档ID
     * @return 文档版本列表（按版本号降序）
     */
    public List<DocumentVersion> getVersions(String documentId, Long userId) {
        Document document = requireDocument(documentId);
        documentAccessService.assertCanRead(document, userId);
        return documentVersionMapper.selectByDocumentId(documentId);
    }

    /**
     * 恢复文档到指定版本。恢复前的内容存成一个历史版本。
     *
     * <p>正文经协同服务整篇替换：打开着的编辑器当场看到，随后的回存也不会把它盖回去。
     * 协同服务替换完会当场回存、更新文档行，所以这一步在事务外面，元数据的事务放在它之后。</p>
     */
    public DocumentVO restoreVersion(String documentId, Integer versionNumber, Long userId) {
        Document before = requireDocument(documentId);
        documentAccessService.assertCanWrite(before, userId);

        DocumentVersion version = documentVersionMapper.selectByDocumentIdAndVersion(documentId, versionNumber);
        if (version == null) {
            throw new BusinessException("版本不存在");
        }

        String content = documentContentService.getVersionContent(documentId, version.getId(), before.getBucketName());
        String previous = collab.overwrite(documentId, content);

        Document document = transactionTemplate.execute(status -> {
            // 恢复前的内容存成一个新版本，恢复错了还能回去；标题和摘要也取恢复前的
            Document current = requireDocument(documentId);
            current.setVersion(current.getVersion() + 1);
            saveVersion(before, current.getVersion(), "恢复版本 " + versionNumber + " 之前的内容", previous);
            current.setTitle(version.getTitle());
            current.setSummary(version.getSummary());
            current.setUpdateTime(LocalDateTime.now());
            documentMapper.updateById(current);
            return current;
        });

        DocumentVO vo = convertToVO(document);
        vo.setContent(content);
        return vo;
    }

    // 正文的字符统计，标签由服务端剥离。
    public DocumentStatsVO getStats(String documentId, Long userId) {
        Document document = requireDocument(documentId);
        documentAccessService.assertCanRead(document, userId);

        // 正文是编辑器派生的 markdown，标记不剥掉会被当成字符数进统计
        String text = DocumentParserUtil.markdownToText(
                documentContentService.getContent(documentId, document.getBucketName()));

        DocumentStatsVO stats = new DocumentStatsVO();
        stats.setTotalCharacters(text.length());
        stats.setLines(text.isEmpty() ? 0 : text.split("\n").length);

        int chinese = 0, english = 0, digits = 0, spaces = 0, punctuations = 0;
        for (char c : text.toCharArray()) {
            if (Character.isIdeographic(c)) {
                chinese++;
            } else if (Character.isLetter(c)) {
                english++;
            } else if (Character.isDigit(c)) {
                digits++;
            } else if (Character.isWhitespace(c)) {
                spaces++;
            } else if (PUNCTUATIONS.indexOf(c) >= 0) {
                punctuations++;
            }
        }
        stats.setChineseCharacters(chinese);
        stats.setEnglishCharacters(english);
        stats.setDigits(digits);
        stats.setSpaces(spaces);
        stats.setPunctuations(punctuations);
        return stats;
    }


    /**
     * 存一个历史版本。先写正文再插记录：正文写不进去就什么都不留，不会有一条读不出正文的版本。
     *
     * @param document 标题和摘要取自它
     * @param versionNumber 这个版本的号，和存完之后文档的版本号相同
     */
    private void saveVersion(Document document, int versionNumber, String changeLog, String content) {
        DocumentVersion version = new DocumentVersion();
        version.setId(IdWorker.get32UUID());
        version.setDocumentId(document.getId());
        version.setVersionNumber(versionNumber);
        version.setTitle(document.getTitle());
        version.setSummary(document.getSummary());
        version.setChangeLog(changeLog);
        version.setCreatedBy(document.getCreatedBy());
        version.setCreateTime(LocalDateTime.now());

        documentContentService.saveVersionContent(document.getId(), version.getId(), document.getBucketName(), content);
        documentVersionMapper.insert(version);
    }

    // 转换文档元数据。需要正文的调用方另行设置 content。
    private DocumentVO convertToVO(Document document) {
        DocumentVO vo = new DocumentVO();
        vo.setId(document.getId());
        vo.setTitle(document.getTitle());
        vo.setSummary(document.getSummary());
        vo.setUserId(document.getUserId());
        vo.setBucketName(document.getBucketName());
        vo.setObjectName(document.getObjectName());
        vo.setCategory(document.getCategory());
        vo.setTags(convertJsonToList(document.getTags()));
        vo.setVersion(document.getVersion());
        vo.setStatus(document.getStatus());
        vo.setCreatedBy(document.getCreatedBy());
        vo.setCreateTime(document.getCreateTime());
        vo.setUpdateTime(document.getUpdateTime());
        return vo;
    }

    /**
     * 将List转换为JSON字符串
     * @param list 字符串列表
     * @return JSON字符串
     */
    private String convertListToJson(List<String> list) {
        if (list == null || list.isEmpty()) {
            return "[]";
        }
        try {
            return objectMapper.writeValueAsString(list);
        } catch (JsonProcessingException e) {
            return "[]";
        }
    }

    /**
     * 将JSON字符串转换为List
     * @param json JSON字符串
     * @return 字符串列表
     */
    private List<String> convertJsonToList(String json) {
        if (json == null || json.isEmpty()) {
            return Collections.emptyList();
        }
        try {
            return Arrays.asList(objectMapper.readValue(json, String[].class));
        } catch (JsonProcessingException e) {
            return Collections.emptyList();
        }
    }
}
