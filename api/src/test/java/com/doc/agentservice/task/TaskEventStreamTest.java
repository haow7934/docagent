package com.doc.agentservice.task;

import org.junit.jupiter.api.Test;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class TaskEventStreamTest {

    private final TaskEventStream stream = new TaskEventStream();

    @Test
    void withoutACursorTheRunIsReplayedFromTheStartThenFollowedLive() {
        stream.beginRun("t");
        stream.publish("t", "task_started", Map.of());
        stream.publish("t", "step_model", Map.of());
        Recorder client = new Recorder();

        stream.attach("t", null, client, this::stopped);
        stream.publish("t", "step_tool", Map.of());

        assertThat(client.types()).containsExactly("task_started", "step_model", "step_tool");
        assertThat(client.retry).isTrue();
    }

    @Test
    void aCursorOfThisRunSkipsWhatTheClientAlreadyHas() {
        stream.beginRun("t");
        stream.publish("t", "task_started", Map.of());
        Recorder first = new Recorder();
        stream.attach("t", null, first, this::stopped);
        stream.publish("t", "step_model", Map.of());
        stream.publish("t", "step_tool", Map.of());

        Recorder again = new Recorder();
        stream.attach("t", first.ids().get(1), again, this::stopped);

        assertThat(again.types()).containsExactly("step_tool");
    }

    /** 上一次运行的游标对这次运行没有意义：从这次运行的开头补发。 */
    @Test
    void aCursorOfAnEarlierRunReplaysThisRunWhole() {
        stream.beginRun("t");
        stream.publish("t", "task_started", Map.of());
        Recorder earlier = new Recorder();
        stream.attach("t", null, earlier, this::stopped);
        stream.endRun("t", null);

        stream.beginRun("t");
        stream.publish("t", "task_continued", Map.of());
        Recorder again = new Recorder();
        stream.attach("t", earlier.ids().get(0), again, this::stopped);

        assertThat(again.types()).containsExactly("task_continued");
    }

    @Test
    void aTaskThatIsNotRunningGetsItsEndAndIsClosed() {
        Recorder client = new Recorder();

        stream.attach("t", null, client, this::stopped);

        assertThat(client.types()).containsExactly("task_finished");
        assertThat(client.completed).isTrue();
    }

    @Test
    void endingTheRunSendsItsEndAndClosesEveryListener() {
        stream.beginRun("t");
        Recorder a = new Recorder();
        Recorder b = new Recorder();
        stream.attach("t", null, a, this::stopped);
        stream.attach("t", null, b, this::stopped);

        stream.publish("t", "step_model", Map.of());
        stream.endRun("t", stopped());

        assertThat(a.types()).containsExactly("step_model", "task_finished");
        assertThat(b.types()).containsExactly("step_model", "task_finished");
        assertThat(a.completed).isTrue();
        assertThat(b.completed).isTrue();
    }

    @Test
    void aTaskHasOneRunAtATime() {
        assertThat(stream.beginRun("t")).isTrue();
        assertThat(stream.beginRun("t")).isFalse();

        stream.endRun("t", null);

        assertThat(stream.beginRun("t")).isTrue();
    }

    /** 客户端收到结束事件就可能立刻续接：那时这个任务必须已经能开始下一次运行。 */
    @Test
    void theRunIsReleasedBeforeItsEndIsSent() {
        stream.beginRun("t");
        boolean[] freeOnArrival = new boolean[1];
        Recorder client = new Recorder() {
            @Override
            public void send(SseEventBuilder builder) throws IOException {
                super.send(builder);
                if (types().contains("task_finished")) {
                    freeOnArrival[0] = stream.beginRun("t");
                }
            }
        };
        stream.attach("t", null, client, this::stopped);

        stream.endRun("t", stopped());

        assertThat(freeOnArrival[0]).isTrue();
    }

    /** 客户端走了，连接写不进去：把它去掉，别的连接照收，运行不受影响。 */
    @Test
    void aGoneClientIsDroppedAndTheOthersStillReceive() {
        stream.beginRun("t");
        Recorder gone = new Recorder();
        Recorder stays = new Recorder();
        stream.attach("t", null, gone, this::stopped);
        stream.attach("t", null, stays, this::stopped);

        gone.broken = true;
        stream.publish("t", "step_model", Map.of());
        gone.broken = false;
        stream.publish("t", "step_tool", Map.of());

        assertThat(gone.types()).isEmpty();
        assertThat(stays.types()).containsExactly("step_model", "step_tool");
    }

    @Test
    void eventsOfATaskWithNoRunAreDropped() {
        stream.publish("t", "task_cancelled", Map.of());
        Recorder client = new Recorder();

        stream.attach("t", null, client, this::stopped);

        assertThat(client.types()).containsExactly("task_finished");
    }

    private TaskEventStream.Event stopped() {
        return new TaskEventStream.Event("task_finished", Map.of());
    }

    /** 记下发到连接上的事件；{@code broken} 时像客户端已经断开那样写不进去。 */
    private static class Recorder extends SseEmitter {

        private final List<String[]> events = new ArrayList<>();
        private boolean retry;
        private boolean completed;
        private boolean broken;

        @Override
        public void send(SseEventBuilder builder) throws IOException {
            if (broken) {
                throw new IOException("client went away");
            }
            StringBuilder text = new StringBuilder();
            builder.build().forEach(part -> {
                if (part.getData() instanceof String s) {
                    text.append(s);
                }
            });
            String id = null;
            String type = null;
            for (String line : text.toString().split("\n")) {
                if (line.startsWith("retry:")) {
                    retry = true;
                } else if (line.startsWith("id:")) {
                    id = line.substring(3);
                } else if (line.startsWith("event:")) {
                    type = line.substring(6);
                }
            }
            if (type != null) {
                events.add(new String[]{id, type});
            }
        }

        @Override
        public void complete() {
            completed = true;
        }

        List<String> types() {
            return events.stream().map(event -> event[1]).toList();
        }

        List<String> ids() {
            return events.stream().map(event -> event[0]).toList();
        }
    }
}
