package com.doc.agent.core.exception;

/**
 * 运行写 checkpoint 时发现它在这期间被改过：任务被取消或删除了。
 * 这次运行就此停下，不再往会话记录里追加任何东西。
 */
public class StaleCheckpointException extends RuntimeException {

    public StaleCheckpointException(String message) {
        super(message);
    }
}
