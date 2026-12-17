package com.nageoffer.ai.tinyagent.controller;

import com.nageoffer.ai.tinyagent.service.AgentService;
import com.nageoffer.ai.tinyagent.store.RuntimeStore;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.Map;

@RestController
@RequestMapping("/api")
public class HealthController {

    private final RuntimeStore store;
    private final AgentService agentService;

    public HealthController(RuntimeStore store, AgentService agentService) {
        this.store = store;
        this.agentService = agentService;
    }

    @GetMapping("/health")
    public Map<String, Object> health() {
        Map<String, Object> settings = store.getSettings();
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("status", "ok");
        result.put("service", "tinyagent");
        result.put("storage", "memory");
        result.put("llmConfigured", agentService.llmConfigured());
        result.put("chatModel", settings.get("chatModel"));
        result.put("skills", agentService.getSkillRegistry().getSkills().size());
        result.put("tools", agentService.baseToolRegistry().getTools().size());
        result.put("knowledgeDocs", store.listKnowledgeDocs().size());
        result.put("customers", store.listCustomers().size());
        return result;
    }
}
