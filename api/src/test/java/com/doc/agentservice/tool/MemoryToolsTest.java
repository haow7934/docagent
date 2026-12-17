package com.doc.agentservice.tool;

import com.doc.agentservice.memory.AgentMemory;
import com.doc.agentservice.memory.AgentMemoryStore;
import com.doc.agentservice.memory.MemoryType;
import com.doc.agentservice.model.AgentState;
import com.doc.agentservice.model.AgentToolResult;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class MemoryToolsTest {

    private final AgentMemoryStore memoryStore = mock(AgentMemoryStore.class);
    private final RememberTool remember = new RememberTool();
    private final ForgetTool forget = new ForgetTool();

    @BeforeEach
    void inject() {
        ReflectionTestUtils.setField(remember, "memoryStore", memoryStore);
        ReflectionTestUtils.setField(forget, "memoryStore", memoryStore);
    }

    /** 记忆属于发起 run 的用户，不属于会话——这是它能跨会话的前提。 */
    @Test
    void remembersAgainstTheUserWhoStartedTheRun() {
        when(memoryStore.remember(any())).thenAnswer(call -> call.getArgument(0));

        AgentToolResult result = remember.execute(new RememberArgs(
                "summary-length", MemoryType.PREFERENCE, "摘要一律控制在 100 字内", null), state());

        assertThat(result.getStatus()).isEqualTo(AgentToolResult.Status.SUCCESS);
        ArgumentCaptor<AgentMemory> saved = ArgumentCaptor.forClass(AgentMemory.class);
        verify(memoryStore).remember(saved.capture());
        assertThat(saved.getValue().getUserId()).isEqualTo(7L);
        assertThat(saved.getValue().getType()).isEqualTo(MemoryType.PREFERENCE.name());
        assertThat(saved.getValue().getSourceTaskId()).isEqualTo("task-1");
    }

    /** 删一条不存在的记忆不是错误，如实回报即可。 */
    @Test
    void forgetReportsWhenThereWasNothingToRemove() {
        when(memoryStore.forget(anyLong(), anyString())).thenReturn(false);

        AgentToolResult result = forget.execute(new ForgetArgs("nope"), state());

        assertThat(result.getStatus()).isEqualTo(AgentToolResult.Status.SUCCESS);
        assertThat(result.getData()).containsEntry("removed", false);
    }

    /** 名称和内容的长度上限写在参数上：模型从 Schema 里看得到，超了网关直接拒绝。 */
    @SuppressWarnings("unchecked")
    @Test
    void theModelSeesHowLongANameAndContentMayBe() {
        Map<String, Object> schema = new AgentToolRegistry(List.of(remember)).modelTools(List.of("remember")).get(0).parameters();

        Map<String, Map<String, Object>> properties = (Map<String, Map<String, Object>>) schema.get("properties");
        assertThat(properties.get("name").get("maxLength")).hasToString("64");
        assertThat(properties.get("content").get("maxLength")).hasToString("500");
    }

    @Test
    void neitherToolNeedsApproval() {
        assertThat(remember.definition().isRequiresApproval()).isFalse();
        assertThat(forget.definition().isRequiresApproval()).isFalse();
    }

    private AgentState state() {
        return AgentState.create("task-1", "session-1", 7L,
                new AgentState.RunConfig("goal", "test-model", "system prompt",
                        List.of("remember", "forget"), null, "all", 6),
                0L);
    }
}
