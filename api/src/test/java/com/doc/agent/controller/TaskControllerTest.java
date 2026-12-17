package com.doc.agent.controller;

import com.doc.agent.service.AgentTaskService;
import com.doc.common.exception.GlobalExceptionHandler;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class TaskControllerTest {

    private MockMvc mockMvc;
    private AgentTaskService agentTaskService;

    @BeforeEach
    void setUp() {
        TaskController controller = new TaskController();
        agentTaskService = mock(AgentTaskService.class);

        ReflectionTestUtils.setField(controller, "agentTaskService", agentTaskService);
        mockMvc = MockMvcBuilders.standaloneSetup(controller)
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }

    @Test
    void manualCancellationIsNotExposed() throws Exception {
        MockMvcBuilders.standaloneSetup(new TaskController()).build()
                .perform(post("/api/agent/tasks/task-2/cancel")).andExpect(status().isNotFound());
    }

    // 归属在 service 里查：controller 不读任务，查不了。错误照常包成 Result。
    @Test
    void rejectingApprovalSurfacesTheServicesOwnershipRefusalAsAResult() throws Exception {
        when(agentTaskService.cancelApproval("task-2"))
                .thenThrow(new SecurityException("No permission to access this Agent task"));

        mockMvc.perform(post("/api/agent/tasks/task-2/approvals/cancel"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(403));
    }
}
