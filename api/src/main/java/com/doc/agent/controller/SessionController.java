package com.doc.agent.controller;

import com.doc.agent.service.SessionService;
import com.doc.common.model.Result;
import com.doc.common.security.RequestUserContext;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

// 对话列表和消息历史。会话不单独创建：发第一条消息时不带 sessionId，服务端就建一个。
@RestController
@RequestMapping("/api/agent/sessions")
@Tag(name = "Agent 会话", description = "会话列表、消息历史、关联文档、删除会话")
public class SessionController {

    @Autowired
    private SessionService sessionService;

    @Autowired
    private RequestUserContext requestUserContext;

    @GetMapping
    @Operation(summary = "列出会话", description = "最近使用的在前，含标题和最后一个任务的 id。documentId 是会话关联的文档；"
            + "没有关联，或文档已删除、不再共享给当前用户时不返回")
    public Result<List<Map<String, Object>>> list() {
        return Result.success(sessionService.listSessions(requestUserContext.getRequiredUserId()));
    }

    @GetMapping("/{sessionId}/history")
    @Operation(summary = "会话的消息历史")
    public Result<List<Map<String, Object>>> history(@PathVariable String sessionId) {
        return Result.success(
                sessionService.getHistoryForUser(sessionId, requestUserContext.getRequiredUserId()));
    }

    @PutMapping("/{sessionId}/document")
    @Operation(summary = "修改会话关联的文档", description = "不传 documentId 是取消关联。"
            + "新会话在发第一条消息时自动关联当时打开着的文档")
    public Result<Boolean> linkDocument(@PathVariable String sessionId,
                                        @RequestParam(required = false) String documentId) {
        sessionService.linkDocument(sessionId, requestUserContext.getRequiredUserId(), documentId);
        return Result.success(true);
    }

    @DeleteMapping("/{sessionId}")
    @Operation(summary = "删除会话", description = "连同消息历史和这个会话里的任务一起删除")
    public Result<Boolean> delete(@PathVariable String sessionId) {
        sessionService.deleteSession(sessionId, requestUserContext.getRequiredUserId());
        return Result.success(true);
    }
}
