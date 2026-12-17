package com.doc.documentservice.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.doc.common.exception.BusinessException;
import com.doc.common.utils.RabbitMQUtil;
import com.doc.config.RabbitMQConfig;
import com.doc.documentservice.client.CollabClient;
import com.doc.documentservice.dto.DocumentCreateDTO;
import com.doc.documentservice.dto.DocumentQueryDTO;
import com.doc.documentservice.dto.DocumentUpdateDTO;
import com.doc.documentservice.entity.Document;
import com.doc.documentservice.entity.DocumentVersion;
import com.doc.documentservice.mapper.DocumentMapper;
import com.doc.documentservice.mapper.DocumentVersionMapper;
import com.doc.documentservice.service.DocumentAccessService;
import com.doc.documentservice.service.DocumentContentService;
import com.doc.documentservice.service.DocumentService;
import com.doc.documentservice.util.DocumentParserUtil;
import com.doc.documentservice.vo.CollaboratorVO;
import com.doc.documentservice.vo.DocumentStatsVO;
import com.doc.documentservice.vo.DocumentVO;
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
import java.util.Map;
import java.util.stream.Collectors;

/**
 * 文档服务实现类
 * 实现文档的CRUD操作和版本控制功能
 * 文档内容存储到MinIO，MySQL只存储元数据和引用
 */
@Service
public class DocumentServiceImpl implements DocumentService {

    private static final Logger log = LoggerFactory.getLogger(DocumentServiceImpl.class);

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
    private RabbitMQUtil rabbitMQUtil;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private CollabClient collab;

    @Autowired
    private TransactionTemplate transactionTemplate;

    @Override
    public DocumentVO create(DocumentCreateDTO dto, Long userId) {
        Document document = insertMetadata(dto.getTitle(), dto.getCategory(), dto.getTags(), userId);
        String markdown = dto.getContent() == null ? "" : dto.getContent();
        try {
            materialize(document, markdown);
        } catch (RuntimeException e) {
            log.error("文档内容落库失败，回滚这次创建: documentId={}", document.getId(), e);
            quietly(() -> documentMapper.deleteById(document.getId()));
            throw e;
        }
        DocumentVO vo = convertToVO(document);
        vo.setContent(markdown);
        return vo;
    }

    @Override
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
        String bucket = storageBucketName(document);
        try {
            // 上传的 md 就是正文，先存成文档自己的正文，协同状态在后台建
            documentContentService.saveContent(document.getId(), bucket, markdown);
            rabbitMQUtil.send(RabbitMQConfig.FILE_EXCHANGE, RabbitMQConfig.FILE_PROCESS_ROUTING_KEY,
                    Map.of("documentId", document.getId()));
        } catch (RuntimeException e) {
            quietly(() -> documentContentService.deleteContent(document.getId(), bucket));
            quietly(() -> documentMapper.deleteById(document.getId()));
            throw new BusinessException("提交导入任务失败: " + e.getMessage());
        }
        return convertToVO(document);
    }

    @Override
    public void importFile(String documentId) {
        Document document = documentMapper.selectById(documentId);
        // 消息可能重投：文档已经被删掉，或者已经处理过，就不再处理
        if (document == null || !Document.STATUS_PROCESSING.equals(document.getStatus())) {
            return;
        }
        try {
            materialize(document, documentContentService.getContent(documentId, storageBucketName(document)));
        } catch (Exception e) {
            // 文档和上传的正文都留着：用户在列表里能看到失败原因，再自己删掉
            log.warn("导入文档失败: documentId={}", documentId, e);
            document.setStatus(Document.STATUS_FAILED);
            document.setSummary("导入失败: " + e.getMessage());
            documentMapper.updateById(document);
        }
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
        String bucket = storageBucketName(document);
        documentContentService.saveYdocState(document.getId(), bucket, collab.convert(markdown));
        documentContentService.saveContent(document.getId(), bucket, markdown);
        document.setSummary(DocumentParserUtil.getSummary(markdown, 200));
        saveVersion(document, document.getVersion(), "初始版本", markdown);
        document.setStatus(Document.STATUS_ACTIVE);
        documentMapper.updateById(document);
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

    /**
     * 更新文档
     * 更新文档内容前先保存当前版本作为历史版本
     * @param id 文档ID
     * @param dto 更新文档请求参数
     * @param userId 更新用户ID
     * @return 更新后的文档VO
     */
    @Override
    public void assertCanWrite(String id, Long userId) {
        documentAccessService.assertCanWrite(requireDocument(id), userId);
    }

    @Override
    public byte[] getYdocState(String id, Long userId) {
        Document document = requireDocument(id);
        documentAccessService.assertCanRead(document, userId);
        assertImported(document);
        return documentContentService.getYdocState(id, storageBucketName(document));
    }

    @Override
    public void saveYdocState(String id, Long userId, byte[] state) {
        Document document = requireDocument(id);
        documentAccessService.assertCanWrite(document, userId);
        assertImported(document);
        documentContentService.saveYdocState(id, storageBucketName(document), state);
    }

    // 还在导入、或者导入失败的文档没有协同状态。协同服务把它当空文档打开的话，
    // 之后的回存会和后台导入互相覆盖，所以协同服务读写它的状态都不让
    private void assertImported(Document document) {
        if (Document.STATUS_PROCESSING.equals(document.getStatus())) {
            throw new BusinessException("文档还在导入，稍后再打开");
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

    @Override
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
        if (dto.getContent() != null) {
            document.setSummary(DocumentParserUtil.getSummary(dto.getContent(), 200));
        }

        // 版本号只在真的存版本时加一。协同服务停止编辑 2 秒就回存一次、Agent 每次改动也回存，
        // 这些自动回存既不建版本也不动版本号，否则版本号会按打字速度往上跳
        if (!dto.isAutosave()) {
            // 存的是保存这一刻的内容：没带正文就读协同服务里的，最后 2 秒还没回存的改动也在里面。
            // 读在改文档行之前，不拿着行锁去调协同服务
            String content = dto.getContent();
            if (content == null) {
                Map<String, Object> view = collab.read(id, userId, 1, Integer.MAX_VALUE);
                if (view.get("error") != null) {
                    throw new BusinessException("读取当前内容失败: " + view.get("error"));
                }
                content = String.valueOf(view.get("markdown"));
            }
            document.setVersion(document.getVersion() + 1);
            saveVersion(document, document.getVersion(), dto.getChangeLog(), content);
        }
        document.setUpdateTime(LocalDateTime.now());
        documentMapper.updateById(document);

        if (dto.getContent() != null) {
            documentContentService.updateContent(id, storageBucketName(document), dto.getContent());
        }

        DocumentVO vo = convertToVO(document);
        vo.setContent(dto.getContent());
        return vo;
    }

    /**
     * 永久删除：正文、协同状态、各版本正文、版本记录和授权一起删掉。
     * 删了找不回，所以只有所有者能删，协作者有写权限也不行。
     *
     * <p>先删存储再删记录：中途失败时文档记录还在，再删一次会把剩下的删完。文档已经不在
     * 时直接返回，所以重放无害（Agent 恢复出来的 run 会重放这一步）。</p>
     */
    @Override
    public void delete(String id, Long userId) {
        Document document = documentMapper.selectById(id);
        if (document == null) {
            return;
        }
        if (!documentAccessService.isOwner(document, userId)) {
            throw new BusinessException("只有文档所有者可以删除");
        }

        documentContentService.deleteContent(id, storageBucketName(document));
        transactionTemplate.executeWithoutResult(status -> {
            documentVersionMapper.delete(new QueryWrapper<DocumentVersion>().eq("document_id", id));
            documentAccessService.revokeAll(id);
            documentMapper.deleteById(id);
        });
    }

    @Override
    @Transactional
    public void grantAccess(String id, Long collaboratorUserId, String role, Long operatorUserId) {
        Document document = requireCollaboratorChange(id, collaboratorUserId, operatorUserId);
        documentAccessService.grantAccess(id, storageBucketName(document), collaboratorUserId, role);
    }

    @Override
    public void revokeAccess(String id, Long collaboratorUserId, Long operatorUserId) {
        requireCollaboratorChange(id, collaboratorUserId, operatorUserId);
        documentAccessService.revokeAccess(id, collaboratorUserId);
    }

    /** 改协作者的前提：操作的人是所有者，被改的不是所有者自己 */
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

    @Override
    public List<CollaboratorVO> listCollaborators(String id, Long userId) {
        Document document = requireDocument(id);
        documentAccessService.assertCanRead(document, userId);
        return documentAccessService.listCollaborators(id);
    }

    /**
     * 根据ID获取文档详情
     * 从MySQL获取元数据，从MinIO获取内容
     * @param id 文档ID
     * @return 文档VO
     */
    @Override
    public DocumentVO getById(String id, Long userId) {
        Document document = requireDocument(id);
        documentAccessService.assertCanRead(document, userId);
        DocumentVO vo = convertToVO(document);
        vo.setCanEdit(documentAccessService.canWrite(document, userId));

        // 从MinIO获取文档内容
        String content = documentContentService.getContent(id, storageBucketName(document));
        vo.setContent(content);
        
        return vo;
    }

    /**
     * 获取用户的文档列表
     * @param userId 用户ID
     * @return 文档VO列表（不包含内容，如需内容需单独调用getById）
     */
    @Override
    public List<DocumentVO> getByUserId(Long userId) {
        List<Document> documents = documentMapper.selectAccessibleByUserId(userId);
        return documents.stream().map(this::convertToVOWithoutContent).collect(Collectors.toList());
    }

    /**
     * 搜索文档：带关键词时按标题匹配，不带时按分类筛选
     * @param dto 查询参数
     * @return 文档VO列表（不包含内容，如需内容需单独调用getById）
     */
    @Override
    public List<DocumentVO> search(DocumentQueryDTO dto, Long userId) {
        List<Document> documents = documentMapper.searchAccessible(userId, dto.getKeyword(), dto.getCategory());
        return documents.stream().map(this::convertToVOWithoutContent).collect(Collectors.toList());
    }

    /**
     * 获取文档的所有版本
     * @param documentId 文档ID
     * @return 文档版本列表（按版本号降序）
     */
    @Override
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
    @Override
    public DocumentVO restoreVersion(String documentId, Integer versionNumber, Long userId) {
        Document before = requireDocument(documentId);
        documentAccessService.assertCanWrite(before, userId);

        DocumentVersion version = documentVersionMapper.selectByDocumentIdAndVersion(documentId, versionNumber);
        if (version == null) {
            throw new BusinessException("版本不存在");
        }

        String content = documentContentService.getVersionContent(documentId, version.getId(), storageBucketName(before));
        String previous = collab.overwrite(documentId, userId, content);

        Document document = transactionTemplate.execute(status -> {
            // 恢复前的内容存成一个新版本，恢复错了还能回去；标题和摘要也取恢复前的
            Document current = requireDocument(documentId);
            current.setVersion(current.getVersion() + 1);
            saveVersion(before, current.getVersion(), "恢复版本 " + versionNumber + " 之前的内容", previous);
            current.setTitle(version.getTitle());
            current.setSummary(version.getSummary());
            current.setKeywords(version.getKeywords());
            current.setUpdateTime(LocalDateTime.now());
            documentMapper.updateById(current);
            return current;
        });

        DocumentVO vo = convertToVO(document);
        vo.setContent(content);
        return vo;
    }

    @Override
    public DocumentStatsVO getStats(String documentId, Long userId) {
        Document document = requireDocument(documentId);
        documentAccessService.assertCanRead(document, userId);

        // 正文是编辑器派生的 markdown，标记不剥掉会被当成字符数进统计
        String text = DocumentParserUtil.markdownToText(
                documentContentService.getContent(documentId, storageBucketName(document)));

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
     * @param document 标题、摘要、关键词取自它
     * @param versionNumber 这个版本的号，和存完之后文档的版本号相同
     */
    private void saveVersion(Document document, int versionNumber, String changeLog, String content) {
        DocumentVersion version = new DocumentVersion();
        version.setId(IdWorker.get32UUID());
        version.setDocumentId(document.getId());
        version.setVersionNumber(versionNumber);
        version.setTitle(document.getTitle());
        version.setSummary(document.getSummary());
        version.setKeywords(document.getKeywords());
        version.setChangeLog(changeLog);
        version.setCreatedBy(document.getCreatedBy());
        version.setCreateTime(LocalDateTime.now());

        documentContentService.saveVersionContent(document.getId(), version.getId(), storageBucketName(document), content);
        documentVersionMapper.insert(version);
    }

    /**
     * 将Document实体转换为DocumentVO（包含内容）
     * @param document 文档实体
     * @return 文档VO
     */
    private DocumentVO convertToVO(Document document) {
        DocumentVO vo = new DocumentVO();
        vo.setId(document.getId());
        vo.setTitle(document.getTitle());
        vo.setSummary(document.getSummary());
        vo.setKeywords(convertJsonToList(document.getKeywords()));
        vo.setUserId(document.getUserId());
        vo.setBucketName(storageBucketName(document));
        vo.setObjectName(storageObjectName(document));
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
     * 将Document实体转换为DocumentVO（不包含内容，用于列表查询）
     * @param document 文档实体
     * @return 文档VO
     */
    private DocumentVO convertToVOWithoutContent(Document document) {
        return convertToVO(document);
    }

    private String storageBucketName(Document document) {
        if (document.getBucketName() != null && !document.getBucketName().isBlank()) {
            return document.getBucketName();
        }
        return documentContentService.getBucketName(document.getUserId());
    }

    private String storageObjectName(Document document) {
        if (document.getObjectName() != null && !document.getObjectName().isBlank()) {
            return document.getObjectName();
        }
        return documentContentService.getObjectName(document.getId());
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
