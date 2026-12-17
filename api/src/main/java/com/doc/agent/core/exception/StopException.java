package com.doc.agent.core.exception;

import com.doc.agent.core.state.StopReason;

// 某一步做不下去了，带着结束原因交给主循环。主循环接住它，按 reason() 结束运行。
public class StopException extends RuntimeException {

    private final StopReason reason;

    public StopException(StopReason reason, String message) {
        super(message);
        this.reason = reason;
    }

    public StopReason reason() {
        return reason;
    }
}
