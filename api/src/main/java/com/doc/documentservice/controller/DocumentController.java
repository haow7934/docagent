package com.doc.documentservice.controller;

import com.doc.common.model.Result;
import com.doc.documentservice.dto.DocumentCreateDTO;
import com.doc.documentservice.dto.DocumentQueryDTO;
import com.doc.documentservice.dto.DocumentUpdateDTO;
import com.doc.documentservice.entity.DocumentVersion;
import com.doc.common.security.RequestUserContext;
import com.doc.documentservice.service.DocumentService;
import com.doc.documentservice.vo.CollaboratorVO;
import com.doc.documentservice.vo.DocumentStatsVO;
import com.doc.documentservice.vo.DocumentVO;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;

/**
 * 文档管理控制器
 * 提供文档的CRUD和版本控制REST API接口
 */
@RestController
@RequestMapping("/api/documents")
@Tag(name = "文档管理", description = "文档创建、更新、删除、查询、版本控制等接口")
public class DocumentController {

    @Autowired
    private DocumentService documentService;

    @Autowired
    private RequestUserContext requestUserContext;

    /**
     * 创建文档
     * @param dto 创建文档请求参数
     * @return 文档VO
     */
    @PostMapping
    @Operation(summary = "创建文档", description = "创建新文档，自动保存初始版本")
    public Result<DocumentVO> create(@RequestBody DocumentCreateDTO dto) {
        Long userId = requestUserContext.getRequiredUserId();
        DocumentVO document = documentService.create(dto, userId);
        return Result.success(document);
    }

    @PostMapping(value = "/upload", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @Operation(summary = "上传 Markdown 文件建文档",
            description = "只收 .md 和 .markdown。文档和正文存好就返回，状态 processing；协同状态在后台建，完成后变成 active，失败变成 failed，原因在 summary 里")
    public Result<DocumentVO> upload(
            @Parameter(description = "Markdown 文件") @RequestParam("file") MultipartFile file,
            @Parameter(description = "分类") @RequestParam(defaultValue = "default") String category) {
        Long userId = requestUserContext.getRequiredUserId();
        return Result.success(documentService.createFromFile(file, category, userId));
    }

    /**
     * 更新文档
     * @param id 文档ID
     * @param dto 更新文档请求参数
     * @return 更新后的文档VO
     */
    @PutMapping("/{id}")
    @Operation(summary = "更新文档", description = "改标题、分类或正文。手动保存（autosave 为 false）时存一个历史版本，协同服务的自动回存不存")
    public Result<DocumentVO> update(
            @Parameter(description = "文档ID") @PathVariable String id,
            @RequestBody DocumentUpdateDTO dto) {
        Long userId = requestUserContext.getRequiredUserId();
        DocumentVO document = documentService.update(id, dto, userId);
        return Result.success(document);
    }

    /**
     * 删除文档
     * @param id 文档ID
     * @return 无
     */
    @DeleteMapping("/{id}")
    @Operation(summary = "删除文档", description = "永久删除文档及其正文、协同状态、版本历史和授权，不可恢复；只有所有者能删")
    public Result<Void> delete(@Parameter(description = "文档ID") @PathVariable String id) {
        Long userId = requestUserContext.getRequiredUserId();
        documentService.delete(id, userId);
        return Result.success();
    }

    /**
     * 添加文档协作者
     * @param id 文档ID
     * @param collaboratorUserId 协作者用户ID
     * @param role 协作角色
     * @return 无
     */
    @PostMapping("/{id}/collaborators/{collaboratorUserId}")
    @Operation(summary = "添加文档协作者",
            description = "为文档授权协作者，已有权限的改成新角色；角色支持 editor/viewer。只有所有者能调，不能改所有者")
    public Result<Void> grantAccess(
            @Parameter(description = "文档ID") @PathVariable String id,
            @Parameter(description = "协作者用户ID") @PathVariable Long collaboratorUserId,
            @Parameter(description = "协作角色") @RequestParam(defaultValue = "editor") String role) {
        Long userId = requestUserContext.getRequiredUserId();
        documentService.grantAccess(id, collaboratorUserId, role, userId);
        return Result.success();
    }

    @DeleteMapping("/{id}/collaborators/{collaboratorUserId}")
    @Operation(summary = "取消共享", description = "只有所有者能调，不能移除所有者")
    public Result<Void> revokeAccess(
            @Parameter(description = "文档ID") @PathVariable String id,
            @Parameter(description = "协作者用户ID") @PathVariable Long collaboratorUserId) {
        Long userId = requestUserContext.getRequiredUserId();
        documentService.revokeAccess(id, collaboratorUserId, userId);
        return Result.success();
    }

    @GetMapping("/{id}/collaborators")
    @Operation(summary = "协作者名单", description = "所有者排第一，其余按共享时间；能读这篇文档的人都能查")
    public Result<List<CollaboratorVO>> listCollaborators(
            @Parameter(description = "文档ID") @PathVariable String id) {
        Long userId = requestUserContext.getRequiredUserId();
        return Result.success(documentService.listCollaborators(id, userId));
    }

    /**
     * 获取文档详情
     * @param id 文档ID
     * @return 文档VO
     */
    @GetMapping("/{id}")
    @Operation(summary = "获取文档详情", description = "根据文档ID获取文档详细信息")
    public Result<DocumentVO> getById(@Parameter(description = "文档ID") @PathVariable String id) {
        Long userId = requestUserContext.getRequiredUserId();
        DocumentVO document = documentService.getById(id, userId);
        return Result.success(document);
    }

    @GetMapping("/{id}/stats")
    @Operation(summary = "获取文档字符统计", description = "统计正文的字数、中英文、数字、标点、段落数")
    public Result<DocumentStatsVO> getStats(@Parameter(description = "文档ID") @PathVariable String id) {
        return Result.success(
                documentService.getStats(id, requestUserContext.getRequiredUserId()));
    }

    /**
     * 协同状态存取。只有 collab-server 会调这两个，走的是当次用户的令牌，
     * 所以文档授权规则和其他接口完全一致。
     *
     * <p>返回裸字节而不是 Result 包装：它是 CRDT 二进制，没有可读结构可言。404 表示还没存过
     * 协同状态，协同服务从空文档开始；其他错误（无权访问、还在导入、存储出错）照常是 HTTP 200
     * 加 JSON 的 Result，协同服务按内容类型认出来，拒绝打开文档。</p>
     */
    @GetMapping(value = "/{id}/ydoc", produces = MediaType.APPLICATION_OCTET_STREAM_VALUE)
    @Operation(summary = "获取协同状态", description = "读取文档的 Y.Doc 二进制状态，未保存过返回 404")
    public ResponseEntity<byte[]> getYdocState(@Parameter(description = "文档ID") @PathVariable String id) {
        byte[] state = documentService.getYdocState(id, requestUserContext.getRequiredUserId());
        return state == null ? ResponseEntity.notFound().build() : ResponseEntity.ok(state);
    }

    @PutMapping(value = "/{id}/ydoc", consumes = MediaType.APPLICATION_OCTET_STREAM_VALUE)
    @Operation(summary = "保存协同状态", description = "保存文档的 Y.Doc 二进制状态")
    public Result<Void> saveYdocState(@Parameter(description = "文档ID") @PathVariable String id,
                                      @RequestBody byte[] state) {
        documentService.saveYdocState(id, requestUserContext.getRequiredUserId(), state);
        return Result.success();
    }

    /**
     * 获取用户文档列表
     * @param userId 用户ID
     * @return 文档VO列表
     */
    @GetMapping("/user/{userId}")
    @Operation(summary = "获取用户文档列表", description = "当前用户能访问的文档：自己的和别人共享的，含导入中和导入失败的，新建的在前。路径里的用户ID必须是当前用户")
    public Result<List<DocumentVO>> getByUserId(@Parameter(description = "用户ID") @PathVariable Long userId) {
        Long currentUserId = requestUserContext.getRequiredUserId();
        if (!currentUserId.equals(userId)) {
            throw new com.doc.common.exception.BusinessException("无权查看其他用户的文档");
        }
        List<DocumentVO> documents = documentService.getByUserId(currentUserId);
        return Result.success(documents);
    }

    /**
     * 搜索文档
     * @param keyword 关键词（可选）
     * @param category 分类（可选）
     * @return 文档VO列表
     */
    @GetMapping("/search")
    @Operation(summary = "搜索文档", description = "在当前用户能访问的文档里按标题搜索；不带关键词时按分类筛选")
    public Result<List<DocumentVO>> search(
            @Parameter(description = "关键词，匹配标题") @RequestParam(required = false) String keyword,
            @Parameter(description = "分类，只在不带关键词时生效") @RequestParam(required = false) String category) {
        DocumentQueryDTO dto = new DocumentQueryDTO();
        dto.setKeyword(keyword);
        dto.setCategory(category);
        Long userId = requestUserContext.getRequiredUserId();
        List<DocumentVO> documents = documentService.search(dto, userId);
        return Result.success(documents);
    }

    /**
     * 获取文档版本列表
     * @param id 文档ID
     * @return 文档版本列表
     */
    @GetMapping("/{id}/versions")
    @Operation(summary = "获取文档版本列表", description = "获取文档的所有历史版本，按版本号降序排列")
    public Result<List<DocumentVersion>> getVersions(@Parameter(description = "文档ID") @PathVariable String id) {
        Long userId = requestUserContext.getRequiredUserId();
        List<DocumentVersion> versions = documentService.getVersions(id, userId);
        return Result.success(versions);
    }

    /**
     * 恢复文档版本
     * @param id 文档ID
     * @param versionNumber 版本号
     * @return 恢复后的文档VO
     */
    @PostMapping("/{id}/restore/{versionNumber}")
    @Operation(summary = "恢复文档版本", description = "将文档恢复到指定版本，自动保存当前版本作为历史版本")
    public Result<DocumentVO> restoreVersion(
            @Parameter(description = "文档ID") @PathVariable String id,
            @Parameter(description = "版本号") @PathVariable Integer versionNumber) {
        Long userId = requestUserContext.getRequiredUserId();
        DocumentVO document = documentService.restoreVersion(id, versionNumber, userId);
        return Result.success(document);
    }
}
