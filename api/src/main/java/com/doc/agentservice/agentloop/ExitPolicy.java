package com.doc.agentservice.agentloop;

import com.doc.agentservice.context.AssistantMessage;
import com.doc.agentservice.model.AgentState;
import com.doc.agentservice.model.StopReason;
import com.doc.agentservice.context.ContextManager;
import com.doc.agentservice.llm.LlmClient;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.Optional;

/**
 * 第 3 步：看模型这一轮的回复和运行状态，决定运行要不要结束。
 *
 * <p>判断分两处：每个调用交出去执行之前（{@link #refuses}），和模型说完之后（{@link #check}）。
 * 某一步做不下去（上下文放不下、调用出错）由那一步抛出
 * {@link com.doc.agentservice.model.StopException}，不经过这里。</p>
 */
@Component
public class ExitPolicy {

    @Value("${ai.agent.max-same-call-failures}")
    private int maxSameCallFailures;

    /**
     * 模型说完之后的判断：要了工具就继续，除非流断开了或者有调用被拦下。回复里只有收完整的调用：
     * 被截断、断开时正在收的那个已经丢掉了。
     *
     * <p>这一轮交出去的调用在判断之前就已经在执行了，判断结果要等它们执行完、这一轮记下之后
     * 才生效，所以结束时会话记录里不会留下有调用没结果的半截。</p>
     *
     * @return 结束的原因；空表示运行继续
     */
    public Optional<StopReason> check(AgentState state,
                                      ContextManager.Context context,
                                      LlmClient.ModelResponse response) {
        // 断开时收完整的调用照常执行、记下，然后结束：断开后重新请求还没做
        if (response.end() == LlmClient.End.INTERRUPTED) {
            return Optional.of(StopReason.MODEL_STREAM_INTERRUPTED);
        }
        // 被拦下过一次（拦下的那次也记一次失败），还原样再发：提示没用，结束
        if (response.message().toolCalls().stream()
                .anyMatch(call -> state.failuresOf(call) > maxSameCallFailures)) {
            return Optional.of(StopReason.REPEATED_TOOL_FAILURE);
        }
        if (response.message().hasToolCalls()) {
            return Optional.empty();
        }
        // 回答写到一半被截断：不能当成正常答复交出去
        if (response.end() == LlmClient.End.TRUNCATED) {
            return Optional.of(StopReason.OUTPUT_TRUNCATED);
        }
        return Optional.of(context.wrapUp() ? StopReason.BUDGET_EXHAUSTED : StopReason.COMPLETED);
    }

    /**
     * 每个调用交出去执行之前的判断：调用一收完整就开始执行，等模型说完再看就拦不住了。
     * 同一个工具、同样的参数已经连续失败到上限，再跑也是一样，不执行，结果里提示换方法，
     * 运行继续；被拦下过还原样再发，这一轮跑完就停（{@link #check}）。
     */
    public boolean refuses(AgentState state, AssistantMessage.ToolCall call) {
        return state.failuresOf(call) >= maxSameCallFailures;
    }
}
