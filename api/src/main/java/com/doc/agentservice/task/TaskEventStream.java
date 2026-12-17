package com.doc.agentservice.task;

import org.springframework.http.MediaType;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

/**
 * 任务的进度流：事件按任务推给正在收听的 SSE 连接；连接断了再接上时，按游标补发。
 *
 * <p>每个正在运行的任务有一份运行日志，记着这次运行发出过的事件和正在收听的连接。发事件
 * 先追加进日志再推给连接；接上时先补发游标之后的事件，再登记连接。三者共用一把按任务的锁，
 * 所以补发完到开始收实时事件之间不重不漏。之所以用日志补发，而不是从会话记录重建：会话
 * 记录先写、事件后发，重建出来的状态会和紧接着发出的那个事件重复。</p>
 *
 * <p>运行结束时关掉所有连接、丢掉日志，之后的结果从 checkpoint 读。日志在进程内存里，
 * 重启就没了；重启前还在跑的运行，启动时已经被标为中断。</p>
 */
@Component
public class TaskEventStream {

    /** 客户端断线后等多久重连。 */
    private static final long RECONNECT_MILLIS = 2_000L;

    private final Map<String, Run> runs = new ConcurrentHashMap<>();

    /** 一个事件：SSE 的 {@code event:} 是类型，{@code data:} 是数据，发送时由 Spring 序列化成 JSON。 */
    public record Event(String type, Object data) {
    }

    /**
     * 一次运行开始：之后这个任务发出的事件都记进这次运行的日志。
     *
     * <p>同一个任务同一时间只有一次运行，靠的就是这里：开跑的入口都要先在运行表里占位，
     * 占位从开跑前（排队也算）一直持续到 {@link #endRun}。只跑一个实例，所以一张进程内的表就够。</p>
     *
     * @return false 表示这个任务已经有一次运行，排队中或在跑
     */
    public boolean beginRun(String taskId) {
        return runs.putIfAbsent(taskId, new Run(UUID.randomUUID().toString().substring(0, 8))) == null;
    }

    /**
     * 一次运行结束：先移出运行表，再发结束事件、关掉所有连接，丢掉日志。
     *
     * <p>顺序不能反：客户端收到结束事件就可能立刻续接，那时这个任务必须已经能开始下一次运行。</p>
     *
     * @param last 结束事件；运行没走到结束（没开跑就放弃，或者在循环外出错）时为 null，
     *             连接直接关掉，客户端重连时按 checkpoint 拿到结束事件
     */
    public void endRun(String taskId, Event last) {
        Run run = runs.remove(taskId);
        synchronized (run) {
            if (last != null) {
                append(run, last);
            }
            run.ended = true;
            run.listeners.forEach(SseEmitter::complete);
            run.listeners.clear();
        }
    }

    /** 任务没有运行在进行时没人收听，事件直接丢掉。 */
    public void publish(String taskId, String type, Map<String, Object> data) {
        Run run = runs.get(taskId);
        if (run == null) {
            return;
        }
        synchronized (run) {
            append(run, new Event(type, data));
        }
    }

    /**
     * 接上一个任务：在运行，就补发游标之后的事件，再登记连接收实时事件；
     * 不在运行，就发结束事件后关闭。
     *
     * @param cursor  客户端最后收到的事件 id；为空、或者属于更早的运行，就从这次运行的开头补发
     * @param stopped 任务不在运行时要发的结束事件，按 checkpoint 生成
     */
    public void attach(String taskId, String cursor, SseEmitter emitter, Supplier<Event> stopped) {
        try {
            emitter.send(SseEmitter.event().reconnectTime(RECONNECT_MILLIS));
        } catch (IOException | IllegalStateException e) {
            return;
        }
        Run run = runs.get(taskId);
        if (run != null) {
            synchronized (run) {
                if (!run.ended) {
                    for (Logged logged : run.after(cursor)) {
                        if (!send(emitter, logged)) {
                            return;
                        }
                    }
                    run.listeners.add(emitter);
                    Runnable leave = () -> {
                        synchronized (run) {
                            run.listeners.remove(emitter);
                        }
                    };
                    emitter.onCompletion(leave);
                    emitter.onTimeout(leave);
                    emitter.onError(error -> leave.run());
                    return;
                }
            }
        }
        send(emitter, new Logged(null, stopped.get()));
        emitter.complete();
    }

    /** 心跳：连接空闲太久会被代理断开；写不进去的连接顺带清掉。 */
    @Scheduled(fixedDelay = 15_000L)
    public void heartbeat() {
        for (Run run : runs.values()) {
            synchronized (run) {
                run.listeners.removeIf(listener -> {
                    try {
                        listener.send(SseEmitter.event().comment("heartbeat"));
                        return false;
                    } catch (IOException | IllegalStateException e) {
                        return true;
                    }
                });
            }
        }
    }

    /** 记进日志再推给连接，写不进去的连接去掉。调用方持有这次运行的锁。 */
    private void append(Run run, Event event) {
        Logged logged = new Logged(run.id + ":" + (run.log.size() + 1), event);
        run.log.add(logged);
        run.listeners.removeIf(listener -> !send(listener, logged));
    }

    /** @return false 表示这个连接已经写不进去了 */
    private boolean send(SseEmitter emitter, Logged logged) {
        SseEmitter.SseEventBuilder event = SseEmitter.event()
                .name(logged.event().type())
                .data(logged.event().data(), MediaType.APPLICATION_JSON);
        if (logged.id() != null) {
            event.id(logged.id());
        }
        try {
            emitter.send(event);
            return true;
        } catch (IOException | IllegalStateException e) {
            return false;
        }
    }

    /** 发出去的一个事件。id 是 {@code runId:序号}，序号从 1 开始。 */
    private record Logged(String id, Event event) {
    }

    private static final class Run {

        private final String id;
        private final List<Logged> log = new ArrayList<>();
        private final List<SseEmitter> listeners = new ArrayList<>();
        private boolean ended;

        private Run(String id) {
            this.id = id;
        }

        /** 游标之后的事件。游标不是这次运行的，就是全部。 */
        private List<Logged> after(String cursor) {
            String prefix = id + ":";
            if (cursor == null || !cursor.startsWith(prefix)) {
                return log;
            }
            try {
                int seen = Integer.parseInt(cursor.substring(prefix.length()));
                return log.subList(Math.min(Math.max(seen, 0), log.size()), log.size());
            } catch (NumberFormatException e) {
                return log;
            }
        }
    }
}
