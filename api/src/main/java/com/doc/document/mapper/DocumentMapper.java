package com.doc.document.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.doc.document.entity.Document;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;

// 文档Mapper接口
@Mapper
public interface DocumentMapper extends BaseMapper<Document> {

    List<Document> selectAccessibleByUserId(@Param("userId") Long userId);

    List<Document> searchAccessible(@Param("userId") Long userId,
                                    @Param("keyword") String keyword);
}
