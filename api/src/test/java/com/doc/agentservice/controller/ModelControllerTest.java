package com.doc.agentservice.controller;

import com.doc.agentservice.config.MultiModelConfig;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class ModelControllerTest {

    /** 列表就是配置里的模型，按配置的顺序；没配 key 的列出来但不可用。 */
    @Test
    void listsTheConfiguredModelsAndMarksThoseWithoutAKey() {
        Map<String, MultiModelConfig.ModelConfig> models = new LinkedHashMap<>();
        models.put("deepseek-flash", model("DeepSeek V4.1 Flash", "key"));
        models.put("gpt-6-luna", model("GPT-6 Luna", ""));
        MultiModelConfig config = new MultiModelConfig();
        config.setModels(models);
        ModelController controller = new ModelController();
        ReflectionTestUtils.setField(controller, "modelConfig", config);

        List<Map<String, Object>> listed = controller.list().getData();

        assertThat(listed).containsExactly(
                Map.of("code", "deepseek-flash", "name", "DeepSeek V4.1 Flash", "available", true),
                Map.of("code", "gpt-6-luna", "name", "GPT-6 Luna", "available", false));
    }

    private static MultiModelConfig.ModelConfig model(String name, String apiKey) {
        MultiModelConfig.ModelConfig model = new MultiModelConfig.ModelConfig();
        model.setName(name);
        model.setApiKey(apiKey);
        return model;
    }
}
