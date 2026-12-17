package com.doc.agentservice.llm;

import com.doc.agentservice.context.UserMessage;
import com.doc.agentservice.config.MultiModelConfig;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import java.util.ArrayList;
import java.util.List;

/** 对配置里每个配了 key 的模型发一句话，失败的列在日志里。 */
@SpringBootTest
@EnabledIfEnvironmentVariable(named = "RUN_LIVE_MODEL_TESTS", matches = "true")
public class AllModelsTest {

    private static final Logger log = LoggerFactory.getLogger(AllModelsTest.class);

    private static final String TEST_PROMPT = "请用100字以内介绍一下你自己";

    @Autowired
    private LlmClient modelClient;

    @Autowired
    private MultiModelConfig modelConfig;

    @Test
    public void testAllModels() {
        List<String> failed = new ArrayList<>();
        modelConfig.getModels().forEach((model, settings) -> {
            if (!settings.available()) {
                log.warn("模型 {} 没有配置 key，跳过", model);
                return;
            }
            try {
                String reply = modelClient.complete(model,
                        List.of(new UserMessage(TEST_PROMPT)), List.of()).message().content();
                log.info("✓ {}: {}", model, reply);
            } catch (Exception e) {
                log.error("✗ {} 调用失败", model, e);
                failed.add(model);
            }
        });
        log.info("失败的模型: {}", failed);
    }
}
