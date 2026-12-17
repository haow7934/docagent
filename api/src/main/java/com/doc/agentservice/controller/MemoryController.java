package com.doc.agentservice.controller;

import com.doc.agentservice.memory.AgentMemory;
import com.doc.agentservice.memory.AgentMemoryStore;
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

/** Agent 跨会话记住的用户事实。 */
@RestController
@RequestMapping("/api/agent/memory")
@Tag(name = "Agent 记忆", description = "查看和删除 Agent 记住的事")
public class MemoryController {

    @Autowired
    private AgentMemoryStore memoryStore;

    @Autowired
    private RequestUserContext requestUserContext;

    @GetMapping
    @Operation(summary = "列出我的记忆")
    public Result<List<AgentMemory>> list() {
        return Result.success(memoryStore.listAll(requestUserContext.getRequiredUserId()));
    }

    @DeleteMapping("/{name}")
    @Operation(summary = "删除一条记忆", description = "按 name 删除")
    public Result<Boolean> delete(@PathVariable String name) {
        return Result.success(memoryStore.forget(requestUserContext.getRequiredUserId(), name));
    }
}
