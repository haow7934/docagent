package com.doc.agentservice.model;

import java.util.List;
import java.util.Map;

/**
 * 让停下等用户的任务接着跑：回答提问、批准操作，或者两者都有。
 *
 * @param idempotencyKey      这次提交的名字，含义同 {@link NewTaskRequest#idempotencyKey()}
 * @param userInputs          回答，键是它回答的那次工具调用的 id
 * @param approvedToolCallIds 批准的调用的 id。一批可能同时停在几个危险调用上，用户可以只批其中几个
 */
public record ContinueTaskRequest(String idempotencyKey,
                                  Map<String, String> userInputs,
                                  List<String> approvedToolCallIds) {

    public ContinueTaskRequest {
        userInputs = userInputs == null ? Map.of() : Map.copyOf(userInputs);
        approvedToolCallIds = approvedToolCallIds == null ? List.of() : List.copyOf(approvedToolCallIds);
    }
}
