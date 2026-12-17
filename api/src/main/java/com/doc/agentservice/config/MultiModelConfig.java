package com.doc.agentservice.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Configuration;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 可选的模型，即 {@code ai.models}。这是模型清单唯一的来源。
 */
@Configuration
@ConfigurationProperties(prefix = "ai")
public class MultiModelConfig {

    /** 键是发给厂商的模型名，也是任务和前端里用的模型代号；按配置文件里的顺序。 */
    private Map<String, ModelConfig> models = new LinkedHashMap<>();

    public Map<String, ModelConfig> getModels() {
        return models;
    }

    public void setModels(Map<String, ModelConfig> models) {
        this.models = models;
    }

    public static class ModelConfig {
        /** 给人看的名字。 */
        private String name;
        private String apiKey;
        private String baseUrl;

        public String getName() {
            return name;
        }

        public void setName(String name) {
            this.name = name;
        }

        public String getApiKey() {
            return apiKey;
        }

        public void setApiKey(String apiKey) {
            this.apiKey = apiKey;
        }

        public String getBaseUrl() {
            return baseUrl;
        }

        public void setBaseUrl(String baseUrl) {
            this.baseUrl = baseUrl;
        }

        /** 配了 API key 才能用。 */
        public boolean available() {
            return apiKey != null && !apiKey.isBlank();
        }
    }
}
