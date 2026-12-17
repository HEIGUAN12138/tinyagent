package com.nageoffer.ai.tinyagent.store;

import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Web 层的运行时内存存储：客户、会话、轨迹、知识库文档、设置。
 * 本机没有 PostgreSQL，因此会话与轨迹均保存在进程内存中，重启即清空。
 */
@Component
public class RuntimeStore {

    private static final DateTimeFormatter TS = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    private static final DateTimeFormatter SHORT_TS = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");

    private final Map<String, Map<String, Object>> customers = new LinkedHashMap<>();
    private final Map<String, Map<String, Object>> sessions = new LinkedHashMap<>();
    private final Map<String, Map<String, Object>> traces = new LinkedHashMap<>();
    private final List<Map<String, Object>> knowledgeDocs = new ArrayList<>();
    private final Map<String, Object> settings = new LinkedHashMap<>();
    private final AtomicInteger seq = new AtomicInteger();

    public RuntimeStore() {
        loadDotEnv();
        seedCustomers();
        seedSettings();
        loadKnowledgeDocs();
    }

    private void loadDotEnv() {
        Path env = Path.of(".env");
        if (!Files.isRegularFile(env)) {
            Path parentEnv = Path.of("..", ".env");
            if (Files.isRegularFile(parentEnv)) {
                env = parentEnv;
            } else {
                return;
            }
        }
        try {
            for (String line : Files.readAllLines(env, StandardCharsets.UTF_8)) {
                String trimmed = line.trim();
                if (trimmed.isEmpty() || trimmed.startsWith("#") || !trimmed.contains("=")) {
                    continue;
                }
                int idx = trimmed.indexOf('=');
                String key = trimmed.substring(0, idx).trim();
                String value = trimmed.substring(idx + 1).trim();
                if (System.getProperty(key) == null && System.getenv(key) == null) {
                    System.setProperty(key, value);
                }
            }
        } catch (IOException e) {
            System.out.println("[Web] 读取 .env 失败：" + e.getMessage());
        }
    }

    private String env(String key, String fallback) {
        String value = System.getenv(key);
        if (value == null || value.isBlank()) {
            value = System.getProperty(key);
        }
        return (value == null || value.isBlank()) ? fallback : value;
    }

    private void seedCustomers() {
        Map<String, Object> c1 = customer("u_1001", "张阿姨", "张",
                "家有老人，偏好操作简单、大按键的智能家电；预算敏感（2000 元以内）；住在 100 平左右的两居室。",
                "2026-06-29 咨询订单 88231 扫地机退款，反馈扫地机无法回充；偏好语音播报功能。",
                "2026-06-29 10:15");
        c1.put("memories", new ArrayList<>(List.of(
                memory("profile:u_1001:family", "家里有老人同住，选购偏好操作简单、带语音播报。", "userProfile", "2026-06-29 10:12"),
                memory("profile:u_1001:budget", "智能家电预算通常在 2000 元以内。", "userProfile", "2026-06-29 10:12"),
                memory("interaction:u_1001:88231", "订单 88231（比特 S10 Pro 扫地机）反馈不回充，已提交退款申请 RF20260629001。", "interactionRecord", "2026-06-29 10:15"))));
        customers.put("u_1001", c1);

        Map<String, Object> c2 = customer("u_1002", "李工", "李",
                "数码爱好者，关注参数对比与跨品类 IoT 生态；拥有比特 Phone S1，家里已部署智能门锁。",
                "2026-06-28 咨询 S10 Pro 与 S11 Pro 差异及音箱搭配方案。",
                "2026-06-28 14:10");
        c2.put("memories", new ArrayList<>(List.of(
                memory("profile:u_1002:device", "已持有比特 Phone S1，偏好整套 IoT 生态联动。", "userProfile", "2026-06-28 14:02"),
                memory("profile:u_1002:interest", "关注产品参数与性价比，喜欢看对比表。", "userProfile", "2026-06-28 14:02"))));
        customers.put("u_1002", c2);

        Map<String, Object> c3 = customer("u_1003", "王同学", "王",
                "学生党，预算 500 元以内，关注耳机性价比与续航；宿舍环境对降噪有需求。",
                "2026-06-27 咨询 500 以内蓝牙降噪耳机推荐。",
                "2026-06-27 20:35");
        c3.put("memories", new ArrayList<>(List.of(
                memory("profile:u_1003:budget", "耳机预算 500 元以内，优先考虑无线降噪。", "userProfile", "2026-06-27 20:30"))));
        customers.put("u_1003", c3);
    }

    private Map<String, Object> customer(String userId, String nickname, String avatar,
                                         String userProfile, String interactionRecord,
                                         String lastActiveAt) {
        Map<String, Object> customer = new LinkedHashMap<>();
        customer.put("userId", userId);
        customer.put("nickname", nickname);
        customer.put("avatar", avatar);
        customer.put("userProfile", userProfile);
        customer.put("interactionRecord", interactionRecord);
        customer.put("memories", new ArrayList<Map<String, Object>>());
        customer.put("lastActiveAt", lastActiveAt);
        return customer;
    }

    private Map<String, Object> memory(String key, String content, String type, String createdAt) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("key", key);
        m.put("content", content);
        m.put("type", type);
        m.put("createdAt", createdAt);
        return m;
    }

    private void seedSettings() {
        settings.put("chatApiUrl", env("TINYAGENT_API_URL",
                "https://dashscope.aliyuncs.com/compatible-mode/v1/chat/completions"));
        settings.put("chatApiKey", env("TINYAGENT_API_KEY", ""));
        settings.put("chatModel", env("TINYAGENT_MODEL", "deepseek-v4-pro"));
        settings.put("embeddingUrl", env("TINYAGENT_EMBEDDING_URL",
                "https://dashscope.aliyuncs.com/compatible-mode/v1/embeddings"));
        settings.put("embeddingModel", env("TINYAGENT_EMBEDDING_MODEL", "text-embedding-v3"));
        settings.put("dbUrl", env("TINYAGENT_DB_URL",
                "jdbc:postgresql://localhost:5432/tinyagent"));
        settings.put("dbStatus", "memory");
        Map<String, Object> budget = new LinkedHashMap<>();
        budget.put("total", 8000);
        budget.put("system", 900);
        budget.put("memory", 600);
        budget.put("tools", 1800);
        budget.put("history", 3200);
        budget.put("current", 1500);
        settings.put("budget", budget);
        settings.put("memoryStrategy", "HybridChatMemory");
        settings.put("memoryStrategies", List.of("InMemoryChatMemory", "SlidingWindowChatMemory",
                "SummaryChatMemory", "HybridChatMemory", "JdbcChatMemory", "PersistentHybridChatMemory"));
    }

    private void loadKnowledgeDocs() {
        try {
            Resource[] resources = new PathMatchingResourcePatternResolver()
                    .getResources("classpath*:knowledge/*.txt");
            for (Resource resource : resources) {
                String source = resource.getFilename();
                if (source == null) {
                    continue;
                }
                String content = new String(resource.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
                addKnowledgeDoc(source, content);
            }
        } catch (IOException e) {
            System.out.println("[Web] 加载知识库文档失败：" + e.getMessage());
        }
    }

    public synchronized List<Map<String, Object>> listCustomers() {
        return new ArrayList<>(customers.values());
    }

    public synchronized Map<String, Object> getCustomer(String userId) {
        return customers.get(userId);
    }

    /**
     * 按 key 写入或更新一条客户长期记忆：存在同 key 则覆盖内容，否则插入到列表头部。
     * source 记录来源（如 assist 表示由客服辅助层自动写入）。
     */
    public synchronized Map<String, Object> upsertMemory(String userId, String key, String content, String type, String source) {
        Map<String, Object> customer = customers.get(userId);
        if (customer == null || key == null || key.isBlank() || content == null || content.isBlank()) {
            return null;
        }
        List<Map<String, Object>> memories = new ArrayList<>();
        Object raw = customer.get("memories");
        if (raw instanceof List<?> list) {
            for (Object item : list) {
                if (item instanceof Map<?, ?> m) {
                    Map<String, Object> copy = new LinkedHashMap<>();
                    for (Map.Entry<?, ?> e : m.entrySet()) {
                        copy.put(String.valueOf(e.getKey()), e.getValue());
                    }
                    memories.add(copy);
                }
            }
        }
        String now = LocalDateTime.now().format(SHORT_TS);
        Map<String, Object> existing = null;
        for (Map<String, Object> m : memories) {
            if (key.equals(m.get("key"))) {
                existing = m;
                break;
            }
        }
        String normalizedType = (type == null || type.isBlank()) ? "interactionRecord" : type;
        if (existing != null) {
            existing.put("content", content);
            existing.put("type", normalizedType);
            existing.put("updatedAt", now);
            if (source != null && !source.isBlank()) {
                existing.put("source", source);
            }
        } else {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("key", key);
            m.put("content", content);
            m.put("type", normalizedType);
            m.put("createdAt", now);
            if (source != null && !source.isBlank()) {
                m.put("source", source);
            }
            memories.add(0, m);
        }
        customer.put("memories", memories);
        customer.put("lastActiveAt", LocalDateTime.now().format(TS));
        return customer;
    }

    public synchronized Map<String, Object> createSession(String userId, String title, String mode) {
        String id = "s_" + System.currentTimeMillis() + "_" + seq.incrementAndGet();
        Map<String, Object> session = new LinkedHashMap<>();
        session.put("id", id);
        session.put("customerId", userId);
        session.put("title", (title == null || title.isBlank()) ? "新对话" : title);
        session.put("mode", (mode == null || mode.isBlank()) ? "react" : mode);
        String now = LocalDateTime.now().format(TS);
        session.put("createdAt", now);
        session.put("updatedAt", now);
        session.put("messages", new ArrayList<Map<String, Object>>());
        sessions.put(id, session);
        return session;
    }

    public synchronized Map<String, Object> getSession(String sessionId) {
        return sessions.get(sessionId);
    }

    public synchronized List<Map<String, Object>> listSessions(String userId) {
        List<Map<String, Object>> result = new ArrayList<>();
        for (Map<String, Object> session : sessions.values()) {
            if (userId == null || userId.isBlank() || userId.equals(session.get("customerId"))) {
                result.add(session);
            }
        }
        result.sort(Comparator.comparing((Map<String, Object> s) -> String.valueOf(s.get("updatedAt"))).reversed());
        return result;
    }

    @SuppressWarnings("unchecked")
    public synchronized void appendMessage(String sessionId, Map<String, Object> message) {
        Map<String, Object> session = sessions.get(sessionId);
        if (session == null) {
            return;
        }
        ((List<Map<String, Object>>) session.get("messages")).add(message);
        session.put("updatedAt", LocalDateTime.now().format(TS));
    }

    public synchronized void deleteSession(String sessionId) {
        sessions.remove(sessionId);
    }

    public synchronized void updateSessionTitle(String sessionId, String title) {
        Map<String, Object> session = sessions.get(sessionId);
        if (session != null) {
            session.put("title", title);
        }
    }

    @SuppressWarnings("unchecked")
    public synchronized void addKnowledgeDoc(String source, String content) {
        Map<String, Object> doc = new LinkedHashMap<>();
        doc.put("source", source);
        doc.put("status", "ready");
        doc.put("updatedAt", LocalDateTime.now().format(SHORT_TS));
        List<Map<String, Object>> chunks = new ArrayList<>();
        int id = 1;
        String[] paragraphs = content.split("\\r?\\n\\s*\\r?\\n");
        for (String paragraph : paragraphs) {
            String text = paragraph.strip();
            if (text.isEmpty()) {
                continue;
            }
            Map<String, Object> chunk = new LinkedHashMap<>();
            chunk.put("id", id++);
            chunk.put("content", text.replaceAll("\\s*\\r?\\n\\s*", " "));
            chunk.put("tokens", (int) Math.ceil(chunk.get("content").toString().length() * 1.5));
            chunks.add(chunk);
        }
        if (chunks.isEmpty()) {
            Map<String, Object> chunk = new LinkedHashMap<>();
            chunk.put("id", 1);
            chunk.put("content", content.strip());
            chunk.put("tokens", (int) Math.ceil(content.length() * 1.5));
            chunks.add(chunk);
        }
        doc.put("chunks", chunks);
        knowledgeDocs.add(doc);
    }

    public synchronized List<Map<String, Object>> listKnowledgeDocs() {
        return new ArrayList<>(knowledgeDocs);
    }

    public synchronized Map<String, Object> findKnowledgeDoc(String source) {
        for (Map<String, Object> doc : knowledgeDocs) {
            if (source.equals(doc.get("source"))) {
                return doc;
            }
        }
        return null;
    }

    public synchronized void removeKnowledgeDoc(String source) {
        knowledgeDocs.removeIf(doc -> source.equals(doc.get("source")));
    }

    public synchronized Map<String, Object> getSettings() {
        return new LinkedHashMap<>(settings);
    }

    public synchronized void updateSettings(Map<String, Object> patch) {
        for (Map.Entry<String, Object> entry : patch.entrySet()) {
            if ("chatApiKey".equals(entry.getKey())) {
                String key = entry.getValue() == null ? "" : entry.getValue().toString();
                if (key.contains("****")) {
                    continue;
                }
                settings.put("chatApiKey", key);
            } else {
                settings.put(entry.getKey(), entry.getValue());
            }
        }
    }

    public synchronized void addTrace(Map<String, Object> trace) {
        traces.put(String.valueOf(trace.get("traceId")), trace);
    }

    public synchronized List<Map<String, Object>> listTraces() {
        return new ArrayList<>(traces.values());
    }

    public synchronized Map<String, Object> getTrace(String traceId) {
        return traces.get(traceId);
    }
}
