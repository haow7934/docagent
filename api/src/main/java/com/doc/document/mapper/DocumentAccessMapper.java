package com.doc.document.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.doc.document.entity.DocumentAccess;
import com.doc.document.vo.CollaboratorVO;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

// 文档协作访问关系 Mapper。
@Mapper
public interface DocumentAccessMapper extends BaseMapper<DocumentAccess> {

    // 协作者名单：谁是所有者按文档记录判断，排第一；其余按共享时间。
    @Select("""
            SELECT a.user_id, u.username,
                   CASE WHEN a.user_id = d.user_id THEN 'owner' ELSE a.role END AS role
            FROM document_access a
            JOIN document d ON d.id = a.document_id
            JOIN `user` u ON u.id = a.user_id
            WHERE a.document_id = #{documentId}
            ORDER BY a.user_id = d.user_id DESC, a.create_time
            """)
    List<CollaboratorVO> selectCollaborators(@Param("documentId") String documentId);
}
