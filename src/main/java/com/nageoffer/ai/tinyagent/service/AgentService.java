package com.nageoffer.ai.tinyagent.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.nageoffer.ai.tinyagent.agent.AgentEventListener;
import com.nageoffer.ai.tinyagent.agent.LlmClient;
import com.nageoffer.ai.tinyagent.agent.ReActAgent;
import com.nageoffer.ai.tinyagent.agent.Tool;
import com.nageoffer.ai.tinyagent.agent.ToolRegistry;
import com.nageoffer.ai.tinyagent.agent.ToolUtils;
import com.nageoffer.ai.tinyagent.agent.memory.ChatMessage;
import com.nageoffer.ai.tinyagent.agent.multiagent.AgentResult;
import com.nageoffer.ai.tinyagent.agent.multiagent.BitMallHandoffTeam;
import com.nageoffer.ai.tinyagent.agent.multiagent.HandoffAgent;
import com.nageoffer.ai.tinyagent.agent.multiagent.HandoffSpecialist;
import com.nageoffer.ai.tinyagent.agent.multiagent.SupervisorAgent;
import com.nageoffer.ai.tinyagent.agent.plan.PlanAndExecuteAgent;
import com.nageoffer.ai.tinyagent.agent.plan.Reflector;
import com.nageoffer.ai.tinyagent.agent.skill.SkillRegistry;
import com.nageoffer.ai.tinyagent.agent.tools.ApplyRefundTool;
import com.nageoffer.ai.tinyagent.agent.tools.CheckWarrantyTool;
import com.nageoffer.ai.tinyagent.agent.tools.CompareProductsTool;
import com.nageoffer.ai.tinyagent.agent.tools.GetCurrentTimeTool;
import com.nageoffer.ai.tinyagent.agent.tools.QueryLogisticsTool;
import com.nageoffer.ai.tinyagent.agent.tools.QueryOrderTool;
import com.nageoffer.ai.tinyagent.agent.tools.RecommendBundleTool;
import com.nageoffer.ai.tinyagent.agent.tools.SearchKnowledgeTool;
import com.nageoffer.ai.tinyagent.store.RuntimeStore;
import com.nageoffer.ai.tinyagent.support.WebChatMemory;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Web 运行入口：按模式（react / plan / multiagent）组装小锡的 Agent 并执行。
 */
@Service
public class AgentService {

    private final RuntimeStore store;
    private final SkillRegistry skillRegistry = new SkillRegistry();
    private final ObjectMapper mapper = new ObjectMapper();

    public AgentService(RuntimeStore store) {
        this.store = store;
        loadSkillsFromClasspath();
    }

    private void loadSkillsFromClasspath() {
        try {
            Path dir = Files.createTempDirectory("tinyagent-skills-");
            Resource[] resources = new PathMatchingResourcePatternResolver()
                    .getResources("classpath*:skills/*.md");
            for (Resource resource : resources) {
                String filename = resource.getFilename();
                if (filename == null) {
                    continue;
                }
                Files.writeString(dir.resolve(filename),
                        new String(resource.getInputStream().readAllBytes(), StandardCharsets.UTF_8),
                        StandardCharsets.UTF_8);
            }
            skillRegistry.loadFromDirectory(dir);
        } catch (IOException e) {
            System.out.println("[Web] 加载技能失败：" + e.getMessage());
        }
    }

    public SkillRegistry getSkillRegistry() {
        return skillRegistry;
    }

    public ToolRegistry baseToolRegistry() {
        ToolRegistry registry = new ToolRegistry();
        registry.register(new QueryOrderTool());
        registry.register(new QueryLogisticsTool());
        registry.register(new ApplyRefundTool());
        registry.register(new SearchKnowledgeTool());
        registry.register(new GetCurrentTimeTool());
        registry.register(new CheckWarrantyTool());
        registry.register(new CompareProductsTool());
        registry.register(new RecommendBundleTool());
        return registry;
    }

    public ToolRegistry agentToolRegistry() {
        return skillRegistry.buildAgentRegistry(baseToolRegistry());
    }

    public boolean llmConfigured() {
        Object key = store.getSettings().get("chatApiKey");
        return key != null && !key.toString().isBlank();
    }

    public LlmClient llmClient() {
        Map<String, Object> settings = store.getSettings();
        String apiKey = String.valueOf(settings.getOrDefault("chatApiKey", ""));
        if (apiKey.isBlank()) {
            throw new IllegalStateException("未配置大模型 API Key：请在「设置」中填写，或在项目根目录 .env 中配置 TINYAGENT_API_KEY");
        }
        return new LlmClient(
                String.valueOf(settings.get("chatApiUrl")),
                apiKey,
                String.valueOf(settings.get("chatModel")));
    }

    @SuppressWarnings("unchecked")
    public String buildMemoryContext(Map<String, Object> customer) {
        if (customer == null) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        String profile = customer.get("userProfile") == null ? "" : customer.get("userProfile").toString();
        if (!profile.isBlank()) {
            sb.append("用户画像：").append(profile).append("\n");
        }
        Object memories = customer.get("memories");
        if (memories instanceof List<?> list && !list.isEmpty()) {
            sb.append("交互记录：\n");
            int count = 0;
            for (Object item : list) {
                if (count >= 3) {
                    break;
                }
                if (item instanceof Map<?, ?> m) {
                    sb.append("- ").append(m.get("content")).append("\n");
                    count++;
                }
            }
        }
        if (sb.length() == 0) {
            return "";
        }
        return "以下是关于当前用户的历史信息，供你参考：\n" + sb;
    }

    @SuppressWarnings("unchecked")
    public List<Map<String, Object>> memoryEntries(Map<String, Object> customer) {
        List<Map<String, Object>> entries = new ArrayList<>();
        if (customer == null) {
            return entries;
        }
        Object memories = customer.get("memories");
        if (memories instanceof List<?> list) {
            for (Object item : list) {
                if (item instanceof Map<?, ?> m) {
                    Map<String, Object> entry = new LinkedHashMap<>();
                    entry.put("key", m.get("key"));
                    entry.put("content", m.get("content"));
                    entry.put("type", m.get("type"));
                    entries.add(entry);
                }
            }
        }
        return entries;
    }

    public String classifyIntent(String message) {
        String text = message == null ? "" : message;
        boolean refund = text.matches(".*(退款|退掉|退货|申请退|要退|能不能退|能退吗).*");
        boolean logistics = text.matches(".*(物流|到哪|快递|发货|签收|到了没|到没).*");
        boolean compare = text.matches(".*(对比|区别|差异|哪个好|怎么选|哪款好|比较).*");
        boolean bundle = text.matches(".*(搭配|套装|组合|配个|配一套|生态|音箱).*");
        boolean knowledge = text.matches(".*(拆封|保修|政策|无理由|故障|不回充|排查|推荐|预算|到账|多久).*");
        if (refund && (logistics || text.matches(".*(不回充|坏了|故障|退).*"))) {
            return "refund";
        }
        if (compare) {
            return "compare";
        }
        if (bundle) {
            return "bundle";
        }
        if (logistics) {
            return "logistics";
        }
        if (knowledge) {
            return "knowledge";
        }
        return "general";
    }

    public List<ChatMessage> historyMessages(String sessionId) {
        List<ChatMessage> history = new ArrayList<>();
        Map<String, Object> session = store.getSession(sessionId);
        if (session == null) {
            return history;
        }
        Object messages = session.get("messages");
        if (!(messages instanceof List<?> list)) {
            return history;
        }
        for (Object item : list) {
            if (!(item instanceof Map<?, ?> m)) {
                continue;
            }
            String role = String.valueOf(m.get("role"));
            Object content = m.get("content");
            if (content == null || content.toString().isBlank()) {
                continue;
            }
            switch (role) {
                case "user" -> history.add(ChatMessage.user(content.toString()));
                case "assistant" -> history.add(ChatMessage.assistant(content.toString()));
                case "system" -> history.add(ChatMessage.system(content.toString()));
                default -> {
                }
            }
        }
        return history;
    }

    public String runReact(String userId, String sessionId, String userMessage,
                           AgentEventListener listener) {
        LlmClient llm = llmClient();
        Map<String, Object> customer = store.getCustomer(userId);
        String memoryContext = buildMemoryContext(customer);
        WebChatMemory memory = new WebChatMemory(historyMessages(sessionId),
                memoryContext.isBlank() ? null : memoryContext, null);
        ReActAgent agent = new ReActAgent(llm, agentToolRegistry(), 10, 8000, memory);
        agent.setListener(listener);
        return agent.run(userMessage);
    }

    public String runPlan(String userId, String userMessage, AgentEventListener listener) {
        LlmClient llm = llmClient();
        String prompt = withMemoryContext(userId, userMessage);
        PlanAndExecuteAgent agent = new PlanAndExecuteAgent(llm, agentToolRegistry(), 2,
                new Reflector(llm));
        agent.setListener(listener);
        return agent.run(prompt);
    }

    public String runMultiagent(String userId, String userMessage, AgentEventListener listener) {
        LlmClient llm = llmClient();
        ToolRegistry supervisorTools = new ToolRegistry();
        for (HandoffAgent handoff : BitMallHandoffTeam.team(llm)) {
            HandoffSpecialist specialist = (HandoffSpecialist) handoff;
            specialist.setListener(listener);
            supervisorTools.register(new SpecialistTool(specialist, listener));
        }
        ReActAgent supervisor = new ReActAgent(llm, supervisorTools,
                SupervisorAgent.SUPERVISOR_PERSONA, 10, 8000);
        supervisor.setListener(listener);
        return supervisor.run(withMemoryContext(userId, userMessage));
    }

    private String withMemoryContext(String userId, String userMessage) {
        String memoryContext = buildMemoryContext(store.getCustomer(userId));
        if (memoryContext.isBlank()) {
            return userMessage;
        }
        return memoryContext + "\n\n用户问题：" + userMessage;
    }

    private static String agentTitle(String name) {
        return switch (name) {
            case "afterSalesSpecialist" -> "售后服务专家";
            case "productSpecialist" -> "商品咨询专家";
            case "iotSpecialist" -> "IoT 搭配专家";
            case "supervisor" -> "主控调度 Supervisor";
            default -> name;
        };
    }

    /**
     * 把 HandoffSpecialist 包装成主管可调用的工具，同时把专家生命周期转成 SSE 事件。
     */
    private static final class SpecialistTool implements Tool {

        private final HandoffSpecialist specialist;
        private final AgentEventListener listener;

        private SpecialistTool(HandoffSpecialist specialist, AgentEventListener listener) {
            this.specialist = specialist;
            this.listener = listener;
        }

        @Override
        public String name() {
            return specialist.name();
        }

        @Override
        public String description() {
            return specialist.description();
        }

        @Override
        public String parameters() {
            return """
                    {
                      "type": "object",
                      "properties": {
                        "task": {
                          "type": "string",
                          "description": "交给该专家处理的完整子任务描述，要自带所有必要上下文（用户原话、涉及的商品名、订单号等），因为专家看不到主管这边的对话历史"
                        }
                      },
                      "required": ["task"]
                    }""";
        }

        @Override
        public String invoke(String input) {
            String task = ToolUtils.extractRequiredField(input, "task");
            if (task.isBlank()) {
                return ToolUtils.missingRequiredField("task");
            }
            String title = agentTitle(specialist.name());
            if (listener != null) {
                listener.onAgentStart(specialist.name(), title);
            }
            AgentResult result = specialist.execute(task);
            if (listener != null) {
                listener.onAgentResult(specialist.name(), result.status().name(),
                        result.summary(), result.facts());
            }
            StringBuilder sb = new StringBuilder(result.summary() == null ? "" : result.summary());
            if (result.facts() != null && !result.facts().isEmpty()) {
                sb.append("\n【结构化事实】");
                result.facts().forEach((k, v) -> sb.append(k).append("=").append(v).append("；"));
            }
            return sb.toString();
        }
    }
}
