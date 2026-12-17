package com.doc.agentservice.controller;

import com.doc.agentservice.task.AgentTaskService;
import com.doc.common.exception.GlobalExceptionHandler;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.server.ResponseStatusException;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 开流之前的错误用真实状态码返回，全局处理在场也一样。 */
class TaskStreamControllerTest {

    private MockMvc mockMvc;
    private AgentTaskService agentTaskService;

    @BeforeEach
    void setUp() {
        TaskStreamController controller = new TaskStreamController();
        agentTaskService = mock(AgentTaskService.class);
        ReflectionTestUtils.setField(controller, "agentTaskService", agentTaskService);
        mockMvc = MockMvcBuilders.standaloneSetup(controller)
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }

    /** 开流之前被拒：真实的状态码加 message，客户端靠状态码决定不再重连。 */
    @Test
    void aRejectedContinueAnswersWithTheRealStatus() throws Exception {
        when(agentTaskService.resume(eq("task-1"), any()))
                .thenThrow(new ResponseStatusException(HttpStatus.CONFLICT, "Task is not waiting for the user"));

        mockMvc.perform(post("/api/agent/tasks/task-1/continue")
                        .contentType(MediaType.APPLICATION_JSON)
                        .accept(MediaType.TEXT_EVENT_STREAM)
                        .content("{\"idempotencyKey\":\"k-1\"}"))
                .andExpect(status().isConflict())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.message").value("Task is not waiting for the user"));
    }

    @Test
    void followingSomeoneElsesTaskIsForbidden() throws Exception {
        doThrow(new SecurityException("No permission to access this Agent task"))
                .when(agentTaskService).attach(eq("task-2"), any(), any());

        mockMvc.perform(get("/api/agent/tasks/task-2/events").accept(MediaType.TEXT_EVENT_STREAM))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.status").value(403));
    }

}
