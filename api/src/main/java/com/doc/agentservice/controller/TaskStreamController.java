package com.doc.agentservice.controller;

import com.doc.agentservice.model.ContinueTaskRequest;
import com.doc.agentservice.model.NewTaskRequest;
import com.doc.agentservice.task.AgentTaskService;
import com.doc.common.exception.BusinessException;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.Map;

/**
 * 发消息和收进度。响应是这个任务的进度流（SSE）：第一个事件带 taskId，最后一个事件带结果，
 * 然后关闭。
 *
 * <p>开流之前出错，返回真实的状态码和带 {@code message} 的 JSON，不包 {@code Result}：
 * 客户端靠状态码判断要不要重连，200 加 {@code Result} 会被当成连接出错而一直重连。
 * 这套错误处理对整个类生效，所以只放返回进度流的接口；查询和管理在 {@link TaskController}。</p>
 */
@RestController
@RequestMapping("/api/agent/tasks")
@Tag(name = "Agent 任务流", description = "发消息并以 SSE 接收任务进度")
public class TaskStreamController {

    private static final String LAST_EVENT_ID = "Last-Event-ID";

    @Autowired
    private AgentTaskService agentTaskService;

    @PostMapping
    @Operation(summary = "开一个新任务",
            description = "响应是任务的进度流。同一个 idempotencyKey 再提交是客户端在重连：按 Last-Event-ID 接上，不再跑一遍")
    public ResponseEntity<SseEmitter> submit(
            @RequestBody NewTaskRequest request,
            @RequestHeader(value = LAST_EVENT_ID, required = false) String lastEventId) {
        return stream(agentTaskService.submit(request), lastEventId);
    }

    @PostMapping("/{taskId}/continue")
    @Operation(summary = "回答提问或批准操作，让任务接着跑",
            description = "响应是任务的进度流。同一个 idempotencyKey 再提交是客户端在重连")
    public ResponseEntity<SseEmitter> continueTask(
            @PathVariable String taskId,
            @RequestBody ContinueTaskRequest request,
            @RequestHeader(value = LAST_EVENT_ID, required = false) String lastEventId) {
        return stream(agentTaskService.resume(taskId, request), lastEventId);
    }

    @GetMapping("/{taskId}/events")
    @Operation(summary = "接上任务的进度流",
            description = "刷新、换设备时用。游标取 Last-Event-ID 请求头或 after 参数；没有游标就从这次运行的开头补发")
    public ResponseEntity<SseEmitter> events(
            @PathVariable String taskId,
            @RequestHeader(value = LAST_EVENT_ID, required = false) String lastEventId,
            @RequestParam(required = false) String after) {
        return stream(taskId, lastEventId != null ? lastEventId : after);
    }

    private ResponseEntity<SseEmitter> stream(String taskId, String cursor) {
        // 不设超时：任务跑多久，流就开多久
        SseEmitter emitter = new SseEmitter(0L);
        agentTaskService.attach(taskId, cursor, emitter);
        // 让 nginx 收到一段转发一段，不攒着
        return ResponseEntity.ok().header("X-Accel-Buffering", "no").body(emitter);
    }

    @ExceptionHandler(ResponseStatusException.class)
    public ResponseEntity<Map<String, Object>> rejected(ResponseStatusException e) {
        return error(HttpStatus.valueOf(e.getStatusCode().value()), e.getReason());
    }

    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<Map<String, Object>> badRequest(IllegalArgumentException e) {
        return error(HttpStatus.BAD_REQUEST, e.getMessage());
    }

    @ExceptionHandler(SecurityException.class)
    public ResponseEntity<Map<String, Object>> forbidden(SecurityException e) {
        return error(HttpStatus.FORBIDDEN, e.getMessage());
    }

    /** 挂载的文档不存在、没有权限之类：错误码本身是 4xx 就用它，否则按参数错误算。 */
    @ExceptionHandler(BusinessException.class)
    public ResponseEntity<Map<String, Object>> business(BusinessException e) {
        HttpStatus status = HttpStatus.resolve(e.getCode());
        return error(status != null && status.is4xxClientError() ? status : HttpStatus.BAD_REQUEST,
                e.getMessage());
    }

    private ResponseEntity<Map<String, Object>> error(HttpStatus status, String message) {
        // 显式给出类型：客户端请求的是 text/event-stream，不给就按它协商，写不出 JSON
        return ResponseEntity.status(status)
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("status", status.value(), "message", message == null ? "" : message));
    }
}
