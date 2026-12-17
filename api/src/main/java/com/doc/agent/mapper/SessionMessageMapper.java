package com.doc.agent.mapper;

import com.doc.agent.entity.SessionMessage;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;

@Mapper
public interface SessionMessageMapper extends BaseMapper<SessionMessage> {

    int insertMessages(@Param("messages") List<SessionMessage> messages);
}
