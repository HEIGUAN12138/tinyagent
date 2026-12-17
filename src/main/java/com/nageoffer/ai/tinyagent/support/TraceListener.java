package com.nageoffer.ai.tinyagent.support;

import com.nageoffer.ai.tinyagent.agent.AgentEventListener;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * 把 Agent 运行期事件既转给 SSE 输出，也累积成一条可持久化/可观测的轨迹。
 */
public class TraceListener implements AgentEventListener {

    private final long startedAt = System.currentTimeMillis();
    private final Consumer<Map<String, Object>> sink;

    private final List<Map<String, Object>> events = new ArrayList<>();
    private List<Map<String, Object>> planSteps = new ArrayList<>();
    private int planReplanCount;
    private final List<Map<String, Object>> agents = new ArrayList<>();
    private Map<String, Object> skill;
    private List<Map<String, Object>> memoryEntries = new ArrayList<>();
    private Map<String, Object> context;

    public TraceListener(Consumer<Map<String, Object>> sink) {
        this.sink = sink;
    }

    private long elapsed() {
        return System.currentTimeMillis() - startedAt;
    }

    private Map<String, Object> base(String type) {
        Map<String, Object> ev = new LinkedHashMap<>();
        ev.put("type", type);
        ev.put("at", elapsed());
        return ev;
    }

    private void push(Map<String, Object> ev, boolean record) {
        if (record) {
            events.add(ev);
        }
        if (sink != null) {
            sink.accept(ev);
        }
    }

    public void pushExternal(String type, Map<String, Object> payload) {
        Map<String, Object> ev = base(type);
        ev.putAll(payload);
        push(ev, true);
    }

    @Override
    public void onThought(int step, String content) {
        Map<String, Object> ev = base("thought");
        ev.put("step", step);
        ev.put("content", content);
        push(ev, true);
    }

    @Override
    public void onAction(int step, String tool, String args, String status, long latencyMs) {
        if ("running".equals(status)) {
            Map<String, Object> ev = base("action");
            ev.put("step", step);
            ev.put("tool", tool);
            ev.put("args", parseArgs(args));
            ev.put("status", "running");
            ev.put("latencyMs", 0);
            push(ev, true);
            return;
        }
        // 找到最近一条同工具/同步骤的 running，原地更新
        Map<String, Object> target = null;
        for (int i = events.size() - 1; i >= 0; i--) {
            Map<String, Object> item = events.get(i);
            if ("action".equals(item.get("type"))
                    && tool != null && tool.equals(item.get("tool"))
                    && Integer.valueOf(step).equals(item.get("step"))) {
                target = item;
                break;
            }
        }
        Map<String, Object> ev = base("action");
        ev.put("step", step);
        ev.put("tool", tool);
        ev.put("args", target != null ? target.get("args") : parseArgs(args));
        ev.put("status", status);
        ev.put("latencyMs", latencyMs);
        if (target != null) {
            target.put("status", status);
            target.put("latencyMs", latencyMs);
        }
        push(ev, false);
    }

    @Override
    public void onObservation(int step, String tool, String result, boolean folded) {
        Map<String, Object> ev = base("observation");
        ev.put("step", step);
        ev.put("tool", tool);
        ev.put("result", result);
        ev.put("folded", folded);
        push(ev, true);
    }

    @Override
    public void onSkill(String name, List<String> tools) {
        Map<String, Object> s = new LinkedHashMap<>();
        s.put("name", name);
        s.put("tools", tools == null ? List.of() : tools);
        this.skill = s;
        Map<String, Object> ev = base("skill");
        ev.putAll(s);
        push(ev, true);
    }

    @Override
    public void onPlan(List<Map<String, Object>> steps, int replanCount) {
        this.planSteps = steps == null ? new ArrayList<>() : steps;
        this.planReplanCount = replanCount;
        Map<String, Object> ev = base("plan");
        ev.put("steps", planSteps);
        ev.put("replanCount", replanCount);
        push(ev, true);
    }

    @Override
    public void onPlanStep(int stepId, String status, String result, List<Map<String, Object>> steps) {
        if (steps != null) {
            this.planSteps = steps;
        }
        Map<String, Object> ev = base("plan_step");
        ev.put("stepId", stepId);
        ev.put("status", status);
        ev.put("result", result);
        ev.put("steps", this.planSteps);
        push(ev, true);
    }

    @Override
    public void onAgentStart(String agent, String title) {
        agents.add(agentEntry(agent, title, "RUNNING", "", Map.of()));
        Map<String, Object> ev = base("agent_start");
        ev.put("agent", agent);
        ev.put("agentTitle", title);
        push(ev, true);
    }

    @Override
    public void onAgentResult(String agent, String status, String summary, Map<String, String> facts) {
        String title = agent;
        for (Map<String, Object> entry : agents) {
            if (agent.equals(entry.get("agent"))) {
                title = String.valueOf(entry.get("agentTitle"));
                entry.put("status", status);
                entry.put("summary", summary == null ? "" : summary);
                entry.put("facts", facts == null ? Map.of() : facts);
                break;
            }
        }
        Map<String, Object> ev = base("agent_result");
        ev.put("agent", agent);
        ev.put("agentTitle", title);
        ev.put("status", status);
        ev.put("summary", summary);
        ev.put("facts", facts == null ? Map.of() : facts);
        push(ev, true);
    }

    @Override
    public void onContext(Map<String, Object> ctx) {
        this.context = ctx;
        Map<String, Object> ev = base("context");
        if (ctx != null) {
            ev.putAll(ctx);
        }
        push(ev, true);
    }

    public void onMemory(List<Map<String, Object>> entries) {
        this.memoryEntries = entries == null ? new ArrayList<>() : entries;
        Map<String, Object> ev = base("memory");
        ev.put("entries", this.memoryEntries);
        push(ev, true);
    }

    private Map<String, Object> agentEntry(String agent, String title, String status,
                                           String summary, Map<String, String> facts) {
        Map<String, Object> entry = new LinkedHashMap<>();
        entry.put("agent", agent);
        entry.put("agentTitle", title);
        entry.put("status", status);
        entry.put("summary", summary);
        entry.put("facts", facts);
        return entry;
    }

    private Object parseArgs(String args) {
        if (args == null || args.isBlank()) {
            return Map.of();
        }
        try {
            return new com.fasterxml.jackson.databind.ObjectMapper().readValue(args, Object.class);
        } catch (Exception e) {
            return args;
        }
    }

    public long getStartedAt() {
        return startedAt;
    }

    public List<Map<String, Object>> getEvents() {
        return events;
    }

    public List<Map<String, Object>> getPlanSteps() {
        return planSteps;
    }

    public int getPlanReplanCount() {
        return planReplanCount;
    }

    public List<Map<String, Object>> getAgents() {
        return agents;
    }

    public Map<String, Object> getSkill() {
        return skill;
    }

    public List<Map<String, Object>> getMemoryEntries() {
        return memoryEntries;
    }

    public Map<String, Object> getContext() {
        return context;
    }
}
