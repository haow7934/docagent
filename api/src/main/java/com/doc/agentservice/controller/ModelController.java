package com.doc.agentservice.controller;

import com.doc.agentservice.config.MultiModelConfig;
import com.doc.common.model.Result;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * 可选的模型列表，给前端的模型选择用。
 */
@RestController
@RequestMapping("/api")
@Tag(name = "模型", description = "可用模型列表")
public class ModelController {

    @Autowired
    private MultiModelConfig modelConfig;

    @GetMapping("/models")
    @Operation(summary = "获取可用模型列表", description = "配置里的全部模型；没配 API key 的 available 为 false")
    public Result<List<Map<String, Object>>> list() {
        return Result.success(modelConfig.getModels().entrySet().stream()
                .map(entry -> Map.<String, Object>of(
                        "code", entry.getKey(),
                        "name", entry.getValue().getName(),
                        "available", entry.getValue().available()))
                .toList());
    }
}
