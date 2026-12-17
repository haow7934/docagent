package com.doc.agentservice.controller;

import com.doc.agentservice.session.SessionManager;
import com.doc.agentservice.task.AgentTaskService;
import com.doc.common.model.Result;
import com.doc.common.security.RequestUserContext;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * 对话列表和消息历史。会话不单独创建：发第一条消息时不带 sessionId，服务端就建一个。
 */
@RestController
@RequestMapping("/api/agent/sessions")
@Tag(name = "Agent 会话", description = "对话列表、消息历史、删除对话")
public class SessionController {

    @Autowired
    private SessionManager sessionManager;

    @Autowired
    private AgentTaskService agentTaskService;

    @Autowired
    private RequestUserContext requestUserContext;

    @GetMapping
    @Operation(summary = "列出会话", description = "最近使用的在前，含标题和最后一个任务的 id")
    public Result<List<Map<String, Object>>> list() {
        return Result.success(sessionManager.listUserSessions(requestUserContext.getRequiredUserId()));
    }

    @GetMapping("/{sessionId}/history")
    @Operation(summary = "会话的消息历史")
    public Result<List<Map<String, Object>>> history(@PathVariable String sessionId) {
        return Result.success(
                sessionManager.getHistoryForUser(sessionId, requestUserContext.getRequiredUserId()));
    }

    @DeleteMapping("/{sessionId}")
    @Operation(summary = "删除会话", description = "连同消息历史和这个会话里的任务一起删除")
    public Result<Boolean> delete(@PathVariable String sessionId) {
        agentTaskService.deleteSession(sessionId);
        return Result.success(true);
    }
}
