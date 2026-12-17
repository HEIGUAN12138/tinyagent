package com.nageoffer.ai.tinyagent.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.nageoffer.ai.tinyagent.agent.ChatResponse;
import com.nageoffer.ai.tinyagent.agent.LlmClient;
import com.nageoffer.ai.tinyagent.agent.memory.ChatMessage;
import com.nageoffer.ai.tinyagent.store.RuntimeStore;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 客服辅助信息生成层：在用户提问后生成意图、身份标签、交流摘要和记忆候选。
 * 采用 LLM 生成 + 规则兜底；独立接口和对话 SSE 都复用这里。
 */
@Service
public class AssistService {

    private static final DateTimeFormatter TS = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final RuntimeStore store;
    private final AgentService agentService;

    public AssistService(RuntimeStore store, AgentService agentService) {
        this.store = store;
        this.agentService = agentService;
    }

    @SuppressWarnings("unchecked")
    public Map<String, Object> analyzeFromSession(String userId, String sessionId, String message) {
        List<ChatMessage> history = new ArrayList<>();
        Map<String, Object> session = (sessionId == null || sessionId.isBlank()) ? null : store.getSession(sessionId);
        if (session != null && session.get("messages") instanceof List<?> messages) {
            int size = messages.size();
            for (int i = 0; i < size; i++) {
                Object item = messages.get(i);
                if (!(item instanceof Map<?, ?> m)) {
                    continue;
                }
                String role = String.valueOf(m.get("role"));
                String content = m.get("content") == null ? "" : m.get("content").toString();
                // 如果调用方已经把当前问题写入了会话，避免重复传给分析器
                if (i == size - 1 && "user".equals(role) && message != null && message.equals(content)) {
                    continue;
                }
                switch (role) {
                    case "user" -> history.add(ChatMessage.user(content));
                    case "assistant" -> history.add(ChatMessage.assistant(content));
                    case "system" -> history.add(ChatMessage.system(content));
                    default -> {
                    }
                }
            }
        }
        return analyze(userId, sessionId, message, history);
    }

    public Map<String, Object> analyze(String userId, String sessionId, String message, List<ChatMessage> history) {
        Map<String, Object> customer = store.getCustomer(userId);
        List<Map<String, Object>> existing = agentService.memoryEntries(customer);

        Map<String, Object> result = null;
        if (agentService.llmConfigured()) {
            try {
                result = generateByLlm(userId, message, history, customer, existing);
            } catch (Exception e) {
                System.out.println("[Assist] LLM 辅助信息生成失败，回退规则：" + e.getMessage());
                result = null;
            }
        }
        if (result == null) {
            result = ruleFallback(userId, message, customer, existing);
        }

        result.put("customerSnapshot", snapshot(customer, userId));
        result.put("recalledMemories", recalled(existing));
        result.put("generatedAt", Instant.now().toString());
        return result;
    }

    /**
     * 把辅助信息里高置信度的记忆候选写回客户档案（最多 2 条）。
     */
    public int saveCandidates(String userId, Map<String, Object> assist) {
        if (assist == null) {
            return 0;
        }
        Object raw = assist.get("newMemoryCandidates");
        if (!(raw instanceof List<?> list)) {
            assist.put("savedMemoryCount", 0);
            return 0;
        }
        int saved = 0;
        for (Object item : list) {
            if (saved >= 2) {
                break;
            }
            if (!(item instanceof Map<?, ?> rawMap)) {
                continue;
            }
            Map<String, Object> candidate = new LinkedHashMap<>();
            for (Map.Entry<?, ?> e : rawMap.entrySet()) {
                candidate.put(String.valueOf(e.getKey()), e.getValue());
            }
            String type = str(candidate.get("type"));
            if (!"userProfile".equals(type) && !"interactionRecord".equals(type)) {
                candidate.put("saved", false);
                continue;
            }
            String content = str(candidate.get("content")).trim();
            if (content.length() < 2) {
                candidate.put("saved", false);
                continue;
            }
            String key = str(candidate.get("key")).trim();
            if (key.isBlank()) {
                String prefix = "userProfile".equals(type) ? "profile:" : "interaction:";
                key = prefix + userId + ":assist:" + System.currentTimeMillis();
                candidate.put("key", key);
            }
            boolean ok = store.upsertMemory(userId, key, content, type, "assist") != null;
            candidate.put("saved", ok);
            if (ok) {
                saved++;
            }
            // 回写规范化后的候选，方便前端/调用方看到最终结果
            if (item instanceof Map) {
                try {
                    ((Map<String, Object>) item).put("key", key);
                    ((Map<String, Object>) item).put("saved", ok);
                } catch (Exception ignored) {
                }
            }
        }
        assist.put("savedMemoryCount", saved);
        return saved;
    }

    private Map<String, Object> generateByLlm(String userId, String message, List<ChatMessage> history,
                                              Map<String, Object> customer,
                                              List<Map<String, Object>> existing) {
        String apiKey = String.valueOf(store.getSettings().getOrDefault("chatApiKey", ""));
        if (apiKey.isBlank()) {
            return null;
        }
        LlmClient client = new LlmClient(
                String.valueOf(store.getSettings().get("chatApiUrl")),
                apiKey,
                String.valueOf(store.getSettings().get("chatModel")));
        ObjectMapper mapper = client.getObjectMapper();
        ArrayNode messages = mapper.createArrayNode();

        ObjectNode system = messages.addObject();
        system.put("role", "system");
        system.put("content", """
                你是电商客服的辅助信息分析助手。请根据客户档案、已有长期记忆、最近会话和当前用户问题，生成给一线客服参考的结构化信息。
                只输出一个 JSON 对象，不要输出 Markdown 代码块，不要输出解释。
                JSON 结构：
                {
                  "intent": {
                    "label": "refund|compare|bundle|logistics|knowledge|general 之一",
                    "confidence": 0.0 到 1.0 的数字,
                    "keywords": ["关键词"],
                    "suggestedRoute": "afterSalesSpecialist|productSpecialist|iotSpecialist|react 之一",
                    "suggestedSkill": "process-refund|order-inquiry|product-comparison|iot-bundle 或空字符串"
                  },
                  "identityTags": ["2 到 4 个简短身份/偏好标签"],
                  "conversationSummary": "1 到 2 句话概括客户当前诉求和已知关键事实",
                  "newMemoryCandidates": [
                    {
                      "type": "userProfile 或 interactionRecord",
                      "key": "profile:客户ID:主题 或 interaction:客户ID:主题",
                      "content": "一条可长期复用的信息，一句话说清",
                      "reason": "为什么值得记住"
                    }
                  ]
                }
                规则：
                1. 只能依据给定材料归纳，不要编造订单号、金额、政策、用户信息；不确定就留空或降低 confidence。
                2. identityTags 要短、稳定、可用于客服识别客户；没有可靠依据就返回空数组。
                3. newMemoryCandidates 最多 2 条；只记录稳定偏好或已发生的关键交互；不要重复已有记忆；没有就返回空数组。
                4. 当前问题只是一句普通咨询、信息不足时，不要生成记忆候选。
                """);

        ObjectNode user = messages.addObject();
        user.put("role", "user");
        user.put("content", buildAnalysisPrompt(userId, message, history, customer, existing));
        ArrayNode emptyTools = mapper.createArrayNode();

        ChatResponse response = client.chatWithTools(messages, emptyTools);
        String raw = response.content();
        if (raw == null || raw.isBlank()) {
            throw new IllegalStateException("模型返回为空");
        }
        JsonNode root = parseJson(rootContent(raw));
        return normalizeLlmResult(userId, root, customer, existing, message);
    }

    private String buildAnalysisPrompt(String userId, String message, List<ChatMessage> history,
                                       Map<String, Object> customer, List<Map<String, Object>> existing) {
        StringBuilder sb = new StringBuilder();
        sb.append("客户 ID：").append(userId).append("\n");
        if (customer != null) {
            sb.append("客户昵称：").append(customer.get("nickname")).append("\n");
            sb.append("用户画像：").append(customer.get("userProfile")).append("\n");
            sb.append("交互记录：").append(customer.get("interactionRecord")).append("\n");
        } else {
            sb.append("客户昵称：未知\n");
        }
        sb.append("\n已有长期记忆：\n");
        if (existing.isEmpty()) {
            sb.append("- 无\n");
        } else {
            int count = 0;
            for (Map<String, Object> m : existing) {
                if (count++ >= 8) {
                    break;
                }
                sb.append("- [").append(m.get("type")).append("] ")
                        .append(m.get("key")).append("：").append(m.get("content")).append("\n");
            }
        }
        sb.append("\n最近会话：\n");
        int start = Math.max(0, history.size() - 8);
        if (history.isEmpty()) {
            sb.append("- 无\n");
        } else {
            for (int i = start; i < history.size(); i++) {
                ChatMessage msg = history.get(i);
                if (msg.role() == ChatMessage.Role.USER) {
                    sb.append("客户：").append(msg.content()).append("\n");
                } else if (msg.role() == ChatMessage.Role.ASSISTANT) {
                    sb.append("客服：").append(msg.content()).append("\n");
                }
            }
        }
        sb.append("\n当前用户问题：").append(message).append("\n");
        sb.append("请输出 JSON：");
        return sb.toString();
    }

    private String rootContent(String raw) {
        String text = raw.trim();
        if (text.startsWith("```")) {
            int firstLine = text.indexOf('\n');
            if (firstLine >= 0) {
                text = text.substring(firstLine + 1);
            }
            int fence = text.lastIndexOf("```");
            if (fence >= 0) {
                text = text.substring(0, fence);
            }
            text = text.trim();
        }
        int start = text.indexOf('{');
        int end = text.lastIndexOf('}');
        if (start >= 0 && end > start) {
            return text.substring(start, end + 1);
        }
        return text;
    }

    private JsonNode parseJson(String content) {
        try {
            return MAPPER.readTree(content);
        } catch (Exception e) {
            throw new IllegalStateException("辅助信息 JSON 解析失败：" + e.getMessage(), e);
        }
    }

    private Map<String, Object> normalizeLlmResult(String userId, JsonNode root, Map<String, Object> customer,
                                                   List<Map<String, Object>> existing, String message) {
        Map<String, Object> fallback = ruleFallback(userId, message, customer, existing);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("source", "llm");

        // intent
        Map<String, Object> fallbackIntent = (Map<String, Object>) fallback.get("intent");
        JsonNode intentNode = root.path("intent");
        String label = intentNode.path("label").asText("").trim();
        if (!List.of("refund", "compare", "bundle", "logistics", "knowledge", "general").contains(label)) {
            label = str(fallbackIntent.get("label"));
        }
        double confidence = intentNode.path("confidence").asDouble(0.6);
        confidence = Math.max(0.0, Math.min(1.0, confidence));
        List<String> keywords = new ArrayList<>();
        if (intentNode.path("keywords").isArray()) {
            for (JsonNode k : intentNode.path("keywords")) {
                String kw = k.asText("").trim();
                if (!kw.isBlank() && keywords.size() < 6) {
                    keywords.add(kw);
                }
            }
        }
        if (keywords.isEmpty()) {
            keywords = (List<String>) fallbackIntent.get("keywords");
        }
        String route = intentNode.path("suggestedRoute").asText("").trim();
        if (!List.of("afterSalesSpecialist", "productSpecialist", "iotSpecialist", "react").contains(route)) {
            route = routeFor(label);
        }
        String skill = intentNode.path("suggestedSkill").asText("").trim();
        if (!List.of("process-refund", "order-inquiry", "product-comparison", "iot-bundle").contains(skill)) {
            skill = skillFor(label);
        }
        Map<String, Object> intent = new LinkedHashMap<>();
        intent.put("label", label);
        intent.put("confidence", confidence);
        intent.put("keywords", keywords);
        intent.put("suggestedRoute", route);
        intent.put("suggestedSkill", skill);
        result.put("intent", intent);

        // identityTags
        List<String> tags = new ArrayList<>();
        if (root.path("identityTags").isArray()) {
            for (JsonNode t : root.path("identityTags")) {
                String tag = t.asText("").trim();
                if (!tag.isBlank() && tag.length() <= 20 && !tags.contains(tag) && tags.size() < 5) {
                    tags.add(tag);
                }
            }
        }
        if (tags.isEmpty()) {
            tags = (List<String>) fallback.get("identityTags");
        }
        result.put("identityTags", tags);

        // conversationSummary
        String summary = root.path("conversationSummary").asText("").trim();
        if (summary.isBlank()) {
            summary = str(fallback.get("conversationSummary"));
        }
        result.put("conversationSummary", summary);

        // newMemoryCandidates
        List<Map<String, Object>> candidates = new ArrayList<>();
        JsonNode candidatesNode = root.path("newMemoryCandidates");
        if (candidatesNode.isArray()) {
            for (JsonNode c : candidatesNode) {
                if (candidates.size() >= 2 || !c.isObject()) {
                    break;
                }
                String type = c.path("type").asText("").trim();
                if (!"userProfile".equals(type) && !"interactionRecord".equals(type)) {
                    continue;
                }
                String content = c.path("content").asText("").trim();
                if (content.length() < 2) {
                    continue;
                }
                String key = c.path("key").asText("").trim();
                if (key.isBlank()) {
                    key = ("userProfile".equals(type) ? "profile:" : "interaction:")
                            + userId + ":assist:" + System.currentTimeMillis();
                }
                Map<String, Object> item = new LinkedHashMap<>();
                item.put("type", type);
                item.put("key", key);
                item.put("content", content);
                item.put("reason", c.path("reason").asText("").trim());
                item.put("saved", false);
                candidates.add(item);
            }
        }
        result.put("newMemoryCandidates", candidates);
        return result;
    }

    private Map<String, Object> ruleFallback(String userId, String message, Map<String, Object> customer,
                                             List<Map<String, Object>> existing) {
        String text = message == null ? "" : message.trim();
        String label = agentService.classifyIntent(text);
        List<String> keywords = new ArrayList<>();
        for (String word : new String[]{"退款", "退货", "物流", "快递", "对比", "区别", "搭配", "套装",
                "保修", "政策", "拆封", "故障", "回充", "推荐", "预算", "到账", "订单"}) {
            if (text.contains(word) && keywords.size() < 6) {
                keywords.add(word);
            }
        }
        Map<String, Object> intent = new LinkedHashMap<>();
        intent.put("label", label);
        intent.put("confidence", 0.5);
        intent.put("keywords", keywords);
        intent.put("suggestedRoute", routeFor(label));
        intent.put("suggestedSkill", skillFor(label));

        String profile = customer == null ? "" : String.valueOf(customer.get("userProfile"));
        String all = profile + " " + text;
        List<String> tags = new ArrayList<>();
        if (all.contains("老人")) tags.add("家有老人");
        if (all.contains("预算")) tags.add("预算敏感");
        if (all.contains("学生")) tags.add("学生党");
        if (all.contains("宠物") || all.contains("猫") || all.contains("狗")) tags.add("养宠家庭");
        if (all.contains("语音")) tags.add("偏好语音播报");
        if (all.contains("降噪")) tags.add("关注降噪");
        if (all.contains("数码") || all.contains("参数")) tags.add("数码参数党");
        if (tags.size() > 4) {
            tags = new ArrayList<>(tags.subList(0, 4));
        }

        String summary = text.length() > 80 ? text.substring(0, 80) + "…" : text;
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("source", "rule");
        result.put("intent", intent);
        result.put("identityTags", tags);
        result.put("conversationSummary", summary.isBlank() ? "暂无摘要" : "用户提出：" + summary);
        result.put("newMemoryCandidates", new ArrayList<>());
        return result;
    }

    private Map<String, Object> snapshot(Map<String, Object> customer, String userId) {
        Map<String, Object> snap = new LinkedHashMap<>();
        if (customer == null) {
            snap.put("userId", userId);
            snap.put("nickname", "未知客户");
            return snap;
        }
        snap.put("userId", customer.get("userId"));
        snap.put("nickname", customer.get("nickname"));
        snap.put("avatar", customer.get("avatar"));
        snap.put("userProfile", customer.get("userProfile"));
        snap.put("interactionRecord", customer.get("interactionRecord"));
        snap.put("lastActiveAt", customer.get("lastActiveAt"));
        Object memories = customer.get("memories");
        snap.put("memoryCount", memories instanceof List<?> l ? l.size() : 0);
        return snap;
    }

    private List<Map<String, Object>> recalled(List<Map<String, Object>> entries) {
        List<Map<String, Object>> result = new ArrayList<>();
        int count = 0;
        for (Map<String, Object> m : entries) {
            if (count++ >= 5) {
                break;
            }
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("key", m.get("key"));
            item.put("content", m.get("content"));
            item.put("type", m.get("type"));
            item.put("source", "existing");
            result.add(item);
        }
        return result;
    }

    private String routeFor(String label) {
        return switch (label) {
            case "refund", "logistics", "knowledge" -> "afterSalesSpecialist";
            case "compare" -> "productSpecialist";
            case "bundle" -> "iotSpecialist";
            default -> "react";
        };
    }

    private String skillFor(String label) {
        return switch (label) {
            case "refund" -> "process-refund";
            case "logistics" -> "order-inquiry";
            case "compare" -> "product-comparison";
            case "bundle" -> "iot-bundle";
            default -> "";
        };
    }

    private String str(Object value) {
        return value == null ? "" : value.toString();
    }
}
