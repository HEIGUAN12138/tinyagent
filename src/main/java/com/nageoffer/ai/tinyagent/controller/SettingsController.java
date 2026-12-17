package com.nageoffer.ai.tinyagent.controller;

import com.fasterxml.jackson.databind.node.ArrayNode;
import com.nageoffer.ai.tinyagent.agent.ChatResponse;
import com.nageoffer.ai.tinyagent.agent.LlmClient;
import com.nageoffer.ai.tinyagent.store.RuntimeStore;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.Map;

@RestController
@RequestMapping("/api/settings")
public class SettingsController {

    private final RuntimeStore store;

    public SettingsController(RuntimeStore store) {
        this.store = store;
    }

    @GetMapping
    public Map<String, Object> get() {
        return mask(store.getSettings());
    }

    @PutMapping
    public Map<String, Object> update(@RequestBody Map<String, Object> body) {
        store.updateSettings(body);
        return mask(store.getSettings());
    }

    @PostMapping("/test")
    public Map<String, Object> test(@RequestBody(required = false) Map<String, Object> body) {
        String type = body == null || body.get("type") == null ? "chat" : body.get("type").toString();
        Map<String, Object> result = new LinkedHashMap<>();
        if ("db".equals(type)) {
            result.put("ok", false);
            result.put("message", "当前为内存存储模式（未连接 PostgreSQL），会话、轨迹与记忆保存在进程内存中，重启即清空");
            return result;
        }
        Map<String, Object> settings = store.getSettings();
        String apiKey = String.valueOf(settings.getOrDefault("chatApiKey", ""));
        if (apiKey.isBlank()) {
            result.put("ok", false);
            result.put("message", "未配置 API Key，请填写后再测试");
            return result;
        }
        try {
            LlmClient client = new LlmClient(
                    String.valueOf(settings.get("chatApiUrl")),
                    apiKey,
                    String.valueOf(settings.get("chatModel")));
            ArrayNode messages = client.getObjectMapper().createArrayNode();
            messages.addObject().put("role", "user").put("content", "请只回复：OK");
            ArrayNode tools = client.getObjectMapper().createArrayNode();
            ChatResponse response = client.chatWithTools(messages, tools);
            result.put("ok", true);
            result.put("message", "连接成功，模型已返回响应：" + (response.content() == null ? "（空）" : response.content().strip()));
        } catch (Exception e) {
            result.put("ok", false);
            result.put("message", "连接失败：" + (e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage()));
        }
        return result;
    }

    @PostMapping("/reset")
    public Map<String, Object> reset() {
        Map<String, Object> defaults = new LinkedHashMap<>();
        defaults.put("chatApiUrl", "https://dashscope.aliyuncs.com/compatible-mode/v1/chat/completions");
        defaults.put("chatApiKey", "");
        defaults.put("chatModel", "deepseek-v4-pro");
        defaults.put("embeddingUrl", "https://dashscope.aliyuncs.com/compatible-mode/v1/embeddings");
        defaults.put("embeddingModel", "text-embedding-v3");
        defaults.put("dbUrl", "jdbc:postgresql://localhost:5432/tinyagent");
        defaults.put("memoryStrategy", "HybridChatMemory");
        defaults.put("dbStatus", "memory");
        store.updateSettings(defaults);
        return mask(store.getSettings());
    }

    private Map<String, Object> mask(Map<String, Object> raw) {
        Map<String, Object> copy = new LinkedHashMap<>(raw);
        Object key = copy.get("chatApiKey");
        if (key != null && !key.toString().isBlank()) {
            String plain = key.toString();
            String masked = plain.length() <= 8
                    ? "****" + plain.substring(Math.max(0, plain.length() - 2))
                    : plain.substring(0, 3) + "****" + plain.substring(plain.length() - 4);
            copy.put("chatApiKey", masked);
        }
        return copy;
    }
}
