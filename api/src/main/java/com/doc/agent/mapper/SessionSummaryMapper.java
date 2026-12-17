package com.doc.agent.mapper;

import com.doc.agent.entity.SessionSummary;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
public interface SessionSummaryMapper extends BaseMapper<SessionSummary> {

    int upsert(@Param("summary") SessionSummary summary);
}
