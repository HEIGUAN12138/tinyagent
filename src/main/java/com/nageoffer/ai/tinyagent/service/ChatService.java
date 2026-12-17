package com.nageoffer.ai.tinyagent.service;

import com.nageoffer.ai.tinyagent.agent.memory.ChatMessage;
import com.nageoffer.ai.tinyagent.store.RuntimeStore;
import com.nageoffer.ai.tinyagent.support.TraceListener;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 一次对话运行的编排：写会话、发事件（meta/memory/token/final/done）、落轨迹。
 */
@Service
public class ChatService {

    private static final AtomicInteger SEQ = new AtomicInteger();

    private final RuntimeStore store;
    private final AgentService agentService;
    private final AssistService assistService;

    public ChatService(RuntimeStore store, AgentService agentService, AssistService assistService) {
        this.store = store;
        this.agentService = agentService;
        this.assistService = assistService;
    }

    public interface EventSink {
        void emit(Map<String, Object> event);
    }

    public static final class Outcome {
        public final Map<String, Object> assistantMessage;
        public final Map<String, Object> trace;
        public final String error;

        public Outcome(Map<String, Object> assistantMessage, Map<String, Object> trace, String error) {
            this.assistantMessage = assistantMessage;
            this.trace = trace;
            this.error = error;
        }

        public String answer() {
            Object content = assistantMessage.get("content");
            return content == null ? "" : content.toString();
        }
    }

    private String nextId(String prefix) {
        return prefix + "_" + System.currentTimeMillis() + "_" + SEQ.incrementAndGet();
    }

    public Outcome run(String sessionId, String userId, String message, String mode, EventSink sink) {
        String text = message == null ? "" : message.trim();
        if (text.isEmpty()) {
            throw new IllegalArgumentException("消息不能为空");
        }
        Map<String, Object> session = (sessionId == null || sessionId.isBlank())
                ? null : store.getSession(sessionId);
        if (session == null) {
            session = store.createSession(userId, text.length() > 16 ? text.substring(0, 16) + "…" : text,
                    mode == null ? "react" : mode);
        }
        String sid = String.valueOf(session.get("id"));
        String owner = userId != null && !userId.isBlank()
                ? userId : String.valueOf(session.get("customerId"));
        if (owner == null || owner.isBlank() || "null".equals(owner)) {
            owner = "u_1001";
        }
        String effectiveMode = (mode == null || mode.isBlank())
                ? String.valueOf(session.getOrDefault("mode", "react")) : mode;
        session.put("mode", effectiveMode);
        Object title = session.get("title");
        if (title == null || title.toString().isBlank() || "新对话".equals(title) || "新会话".equals(title)) {
            session.put("title", text.length() > 16 ? text.substring(0, 16) + "…" : text);
        }

        long started = System.currentTimeMillis();
        String traceId = "tr_" + Long.toString(started, 36) + SEQ.incrementAndGet();
        String intent = agentService.classifyIntent(text);
        Map<String, Object> customer = store.getCustomer(owner);

        Map<String, Object> userMessage = new LinkedHashMap<>();
        userMessage.put("id", nextId("m"));
        userMessage.put("role", "user");
        userMessage.put("content", text);
        userMessage.put("at", started);
        // 在写入本轮用户消息之前取会话历史，供客服辅助层分析使用
        List<ChatMessage> historyBefore = agentService.historyMessages(sid);
        store.appendMessage(sid, userMessage);

        TraceListener listener = new TraceListener(sink == null ? null : sink::emit);
        Map<String, Object> meta = new LinkedHashMap<>();
        meta.put("type", "meta");
        meta.put("traceId", traceId);
        meta.put("mode", effectiveMode);
        meta.put("intent", intent);
        if (sink != null) {
            sink.emit(meta);
        }

        // 客服辅助信息生成：意图、身份标签、交流摘要、记忆候选；高置信度候选自动写回客户档案
        Map<String, Object> assist = null;
        try {
            assist = assistService.analyze(owner, sid, text, historyBefore);
            assistService.saveCandidates(owner, assist);
            listener.pushExternal("assist", Map.of("assist", assist));
        } catch (Exception e) {
            System.out.println("[Assist] 客服辅助信息生成失败：" + e.getMessage());
            assist = null;
        }

        List<Map<String, Object>> memoryEntries = agentService.memoryEntries(customer);
        if (!memoryEntries.isEmpty()) {
            listener.onMemory(memoryEntries);
        }

        String answer = "";
        String error = null;
        try {
            answer = switch (effectiveMode) {
                case "plan" -> agentService.runPlan(owner, text, listener);
                case "multiagent" -> agentService.runMultiagent(owner, text, listener);
                default -> agentService.runReact(owner, sid, text, listener);
            };
            if (answer == null) {
                answer = "";
            }
        } catch (Exception e) {
            error = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            System.out.println("[Chat] 运行失败：" + error);
        }
        long latency = System.currentTimeMillis() - started;

        if (sink != null) {
            if (error != null) {
                Map<String, Object> ev = new LinkedHashMap<>();
                ev.put("type", "error");
                ev.put("message", error);
                sink.emit(ev);
            } else {
                streamTokens(answer, sink);
                Map<String, Object> fin = new LinkedHashMap<>();
                fin.put("type", "final");
                sink.emit(fin);
            }
            Map<String, Object> done = new LinkedHashMap<>();
            done.put("type", "done");
            done.put("latencyMs", latency);
            sink.emit(done);
        }

        List<Map<String, Object>> traceEvents = new ArrayList<>();
        Map<String, Object> metaEvent = new LinkedHashMap<>();
        metaEvent.put("type", "meta");
        metaEvent.put("at", 0);
        metaEvent.put("traceId", traceId);
        metaEvent.put("mode", effectiveMode);
        metaEvent.put("intent", intent);
        traceEvents.add(metaEvent);
        traceEvents.addAll(listener.getEvents());

        Map<String, Object> assistantMessage = new LinkedHashMap<>();
        assistantMessage.put("id", nextId("m"));
        assistantMessage.put("role", "assistant");
        assistantMessage.put("content", answer);
        assistantMessage.put("events", traceEvents);
        assistantMessage.put("planSteps", listener.getPlanSteps());
        assistantMessage.put("planReplan", listener.getPlanReplanCount());
        assistantMessage.put("agents", listener.getAgents());
        assistantMessage.put("context", listener.getContext());
        assistantMessage.put("skill", listener.getSkill());
        assistantMessage.put("memoryEntries", listener.getMemoryEntries());
        assistantMessage.put("hasMemory", !listener.getMemoryEntries().isEmpty());
        assistantMessage.put("final", true);
        assistantMessage.put("done", true);
        assistantMessage.put("error", error);
        assistantMessage.put("mode", effectiveMode);
        assistantMessage.put("traceId", traceId);
        assistantMessage.put("intent", intent);
        assistantMessage.put("assist", assist);
        assistantMessage.put("startedAt", started);
        assistantMessage.put("latencyMs", latency);
        assistantMessage.put("at", System.currentTimeMillis());
        store.appendMessage(sid, assistantMessage);

        Map<String, Object> trace = new LinkedHashMap<>();
        trace.put("traceId", traceId);
        trace.put("sessionId", sid);
        trace.put("customer", customer == null ? owner : customer.get("nickname"));
        trace.put("customerId", owner);
        trace.put("mode", effectiveMode);
        trace.put("events", traceEvents);
        trace.put("eventsCount", traceEvents.size());
        trace.put("latencyMs", latency);
        trace.put("status", error == null ? "success" : "error");
        trace.put("startedAt", Instant.ofEpochMilli(started).toString());
        trace.put("question", text);
        trace.put("answer", answer);
        trace.put("intent", intent);
        trace.put("assist", assist);
        trace.put("context", listener.getContext());
        trace.put("planSteps", listener.getPlanSteps());
        trace.put("planReplan", listener.getPlanReplanCount());
        trace.put("agents", listener.getAgents());
        trace.put("skill", listener.getSkill());
        trace.put("memoryEntries", listener.getMemoryEntries());
        trace.put("final", true);
        trace.put("error", error);
        store.addTrace(trace);

        return new Outcome(assistantMessage, trace, error);
    }

    private void streamTokens(String answer, EventSink sink) {
        if (answer == null || answer.isEmpty()) {
            return;
        }
        int chunkSize = 48;
        for (int i = 0; i < answer.length(); i += chunkSize) {
            Map<String, Object> token = new LinkedHashMap<>();
            token.put("type", "token");
            token.put("delta", answer.substring(i, Math.min(answer.length(), i + chunkSize)));
            sink.emit(token);
        }
    }
}
