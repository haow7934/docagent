package com.doc.agentservice.model;

/**
 * 开一个新任务。
 *
 * @param sessionId      接着哪个会话说；为空就新开一个
 * @param model          用哪个模型；为空用默认模型
 * @param documentId     挂载的文档；为空就是不挂
 * @param workspace      Agent 能看到的文档范围；为空是 {@code all}
 * @param idempotencyKey 这次提交的名字，一次用户操作一个。同一个键再提交是同一件事：
 *                       客户端重连时重发的请求，接上原来的运行，不会再跑一遍
 */
public record NewTaskRequest(String task,
                             String sessionId,
                             String model,
                             String documentId,
                             String workspace,
                             String idempotencyKey) {
}
