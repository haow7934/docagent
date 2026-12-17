package com.doc.agentservice.controller;

import com.doc.agentservice.model.AgentTaskResponse;
import com.doc.agentservice.task.AgentTaskService;
import com.doc.common.model.Result;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 任务的查询和管理。发消息、收进度在 {@link TaskStreamController}：那边返回 SSE，错误的返回方式不同。
 */
@RestController
@RequestMapping("/api/agent/tasks")
@Tag(name = "Agent 任务", description = "查询、取消、删除任务")
public class TaskController {

    @Autowired
    private AgentTaskService agentTaskService;

    @GetMapping("/{taskId}")
    @Operation(summary = "查询任务快照", description = "状态、答复、每一步的工具调用和结果")
    public Result<AgentTaskResponse> get(@PathVariable String taskId) {
        return Result.success(agentTaskService.getTask(taskId));
    }

    @PostMapping("/{taskId}/cancel")
    @Operation(summary = "取消任务", description = "运行中的任务在下一次写 checkpoint 时停下；已结束的任务不受影响")
    public Result<Boolean> cancel(@PathVariable String taskId) {
        return Result.success(agentTaskService.cancelTask(taskId));
    }

    @PostMapping("/{taskId}/approvals/cancel")
    @Operation(summary = "拒绝待批准的操作", description = "一批操作是一起批准的，拒绝就取消整个任务")
    public Result<Boolean> rejectApprovals(@PathVariable String taskId) {
        return Result.success(agentTaskService.cancelApproval(taskId));
    }

    @DeleteMapping("/{taskId}")
    @Operation(summary = "删除任务")
    public Result<Boolean> delete(@PathVariable String taskId) {
        return Result.success(agentTaskService.deleteTask(taskId));
    }
}
