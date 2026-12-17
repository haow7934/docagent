package com.doc.documentservice.service;

import com.doc.documentservice.dto.DocumentCreateDTO;
import com.doc.documentservice.dto.DocumentQueryDTO;
import com.doc.documentservice.dto.DocumentUpdateDTO;
import com.doc.documentservice.entity.DocumentVersion;
import com.doc.documentservice.vo.CollaboratorVO;
import com.doc.documentservice.vo.DocumentStatsVO;
import com.doc.documentservice.vo.DocumentVO;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;

/**
 * 文档服务接口
 * 提供文档的创建、更新、删除、查询、版本控制等核心业务功能
 */
public interface DocumentService {

    /**
     * 创建文档
     * @param dto 创建文档请求参数
     * @param userId 创建用户ID
     * @return 文档VO
     */
    DocumentVO create(DocumentCreateDTO dto, Long userId);

    /**
     * 上传 Markdown 文件建文档。文档记录和正文存好（状态 processing）就返回，往 MQ 发一条导入消息，
     * 建协同状态由 {@link #importFile} 在后台做，大文件不用让请求一直等着。
     */
    DocumentVO createFromFile(MultipartFile file, String category, Long userId);

    /**
     * 导入消息的消费者调用：读出正文、建协同状态，成功后状态改成 active，失败改成 failed。
     * 不抛异常：失败重投一次结果也一样，所以失败只记在文档上。
     */
    void importFile(String documentId);

    /**
     * 更新文档
     * @param id 文档ID
     * @param dto 更新文档请求参数
     * @param userId 更新用户ID
     * @return 更新后的文档VO
     */
    DocumentVO update(String id, DocumentUpdateDTO dto, Long userId);

    /**
     * 永久删除文档及其正文、协同状态、版本历史和授权。文档不存在时什么都不做。
     * @param id 文档ID
     * @param userId 删除用户ID
     */
    void delete(String id, Long userId);

    /**
     * 授权用户协作访问文档，已有权限的改成新角色。只有所有者能调，不能改所有者自己。
     */
    void grantAccess(String id, Long collaboratorUserId, String role, Long operatorUserId);

    /**
     * 取消共享。只有所有者能调，不能移除所有者。
     */
    void revokeAccess(String id, Long collaboratorUserId, Long operatorUserId);

    /**
     * 协作者名单，所有者排第一。能读这篇文档的人都能查。
     */
    List<CollaboratorVO> listCollaborators(String id, Long userId);

    /**
     * 根据ID获取文档详情
     * @param id 文档ID
     * @return 文档VO
     */
    DocumentVO getById(String id, Long userId);

    /**
     * 写权限断言。协同编辑绕过 update()，落地在 collab-server 上，
     * 权限只能在放行前单独查一次。
     */
    void assertCanWrite(String id, Long userId);

    /**
     * 读取协同文档的 CRDT 状态，没有则返回 null。
     */
    byte[] getYdocState(String id, Long userId);

    /**
     * 保存协同文档的 CRDT 状态。
     */
    void saveYdocState(String id, Long userId, byte[] state);

    /**
     * 获取用户的文档列表
     * @param userId 用户ID
     * @return 文档VO列表
     */
    List<DocumentVO> getByUserId(Long userId);

    /**
     * 搜索文档
     * @param dto 查询参数（支持关键词、分类）
     * @return 文档VO列表
     */
    List<DocumentVO> search(DocumentQueryDTO dto, Long userId);

    /**
     * 获取文档的所有版本
     * @param documentId 文档ID
     * @return 文档版本列表
     */
    List<DocumentVersion> getVersions(String documentId, Long userId);

    /**
     * 恢复文档到指定版本
     * @param documentId 文档ID
     * @param versionNumber 版本号
     * @param userId 操作用户ID
     * @return 恢复后的文档VO
     */
    DocumentVO restoreVersion(String documentId, Integer versionNumber, Long userId);

    /** 正文的字符统计，标签由服务端剥离。 */
    DocumentStatsVO getStats(String documentId, Long userId);
}
