package com.nageoffer.ai.tinyagent.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.nageoffer.ai.tinyagent.agent.Tool;
import com.nageoffer.ai.tinyagent.agent.skill.Skill;
import com.nageoffer.ai.tinyagent.service.AgentService;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 可编辑配置接口：技能 / 智能体 / 工具（来源均为后端真实注册表）。
 */
@RestController
@RequestMapping("/api")
public class ConfigController {

    private static final Map<String, String> SKILL_TITLES = Map.of(
            "order-inquiry", "订单全流程查询",
            "process-refund", "退款处理",
            "product-comparison", "商品对比",
            "iot-bundle", "IoT 搭配推荐");

    private static final Map<String, String[]> TOOL_META = Map.of(
            "queryOrder", new String[]{"订单查询", "订单"},
            "queryLogistics", new String[]{"物流查询", "物流"},
            "applyRefund", new String[]{"申请退款", "售后"},
            "searchKnowledge", new String[]{"知识库检索", "知识库"},
            "getCurrentTime", new String[]{"当前时间", "系统"},
            "checkWarranty", new String[]{"保修核验", "售后"},
            "compareProducts", new String[]{"商品对比", "商品"},
            "recommendBundle", new String[]{"IoT 搭配", "商品"});

    private static final Map<String, Object> SAMPLE_INPUTS = Map.of(
            "queryOrder", Map.of("orderId", "88231"),
            "queryLogistics", Map.of("trackingNo", "SF1234567890"),
            "applyRefund", Map.of("orderId", "88231", "reason", "质量问题：扫地机无法回充"),
            "searchKnowledge", Map.of("query", "扫地机拆封后还能退吗"),
            "getCurrentTime", Map.of(),
            "checkWarranty", Map.of("signDate", "2026-06-20", "warrantyYears", 1, "noReturnDays", 7),
            "compareProducts", Map.of("nameA", "比特 S10 Pro 扫地机", "nameB", "比特 S10 Lite 扫地机"),
            "recommendBundle", Map.of("preferredProduct", "比特 Phone S1", "preferences", "运动健康"));

    private final AgentService agentService;
    private final ObjectMapper mapper = new ObjectMapper();

    public ConfigController(AgentService agentService) {
        this.agentService = agentService;
    }

    @GetMapping("/skills")
    public Map<String, Object> skills() {
        List<Map<String, Object>> list = new ArrayList<>();
        for (Skill skill : agentService.getSkillRegistry().getSkills()) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("name", skill.getName());
            item.put("title", SKILL_TITLES.getOrDefault(skill.getName(), skill.getName()));
            item.put("description", skill.getDescription());
            item.put("tools", skill.getTools());
            item.put("parameters", null);
            item.put("enabled", true);
            item.put("body", skill.getInstructions());
            list.add(item);
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("skills", list);
        return result;
    }

    @GetMapping("/agents")
    public Map<String, Object> agents() {
        List<Map<String, Object>> list = new ArrayList<>();
        list.add(agent("productSpecialist", "商品咨询专家",
                "负责商品规格对比、选购建议、功能咨询。用户问某款产品好不好、两款怎么选、参数差异、适合什么人用时找他。",
                List.of("compareProducts", "searchKnowledge"), "#409eff",
                "有主见的导购人设；先查知识库再下结论；对比必须基于工具返回的规格数据。"));
        list.add(agent("afterSalesSpecialist", "售后服务专家",
                "负责查订单、查物流、核验保修状态、故障排查、退款换货边界。用户问在不在保、故障怎么处理、订单物流或退款条件时找他。",
                List.of("queryOrder", "queryLogistics", "searchKnowledge", "checkWarranty", "applyRefund"),
                "#67c23a",
                "严谨的售后人设；任何结论必须落到订单、政策或保修核验结果上，不凭空承诺退款。"));
        list.add(agent("iotSpecialist", "IoT 搭配专家",
                "负责智能硬件的跨品类生态搭配、套装组合推荐与组合价测算。用户想给已有设备配一套、预算内组合购买时找他。",
                List.of("recommendBundle", "searchKnowledge"), "#e6a23c",
                "生态顾问人设；按使用场景给组合，说明组合价与节省金额。"));
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("agents", list);
        return result;
    }

    private Map<String, Object> agent(String name, String title, String description,
                                      List<String> tools, String color, String promptPoints) {
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("name", name);
        item.put("title", title);
        item.put("description", description);
        item.put("tools", tools);
        item.put("color", color);
        item.put("promptPoints", promptPoints);
        return item;
    }

    @GetMapping("/tools")
    public Map<String, Object> tools() {
        List<Map<String, Object>> list = new ArrayList<>();
        for (Tool tool : agentService.baseToolRegistry().getTools()) {
            String[] meta = TOOL_META.getOrDefault(tool.name(), new String[]{tool.name(), "系统"});
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("name", tool.name());
            item.put("label", meta[0]);
            item.put("description", tool.description());
            item.put("module", meta[1]);
            item.put("mock", true);
            item.put("parameters", parseJson(tool.parameters()));
            item.put("sampleInput", SAMPLE_INPUTS.getOrDefault(tool.name(), Map.of()));
            list.add(item);
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("tools", list);
        return result;
    }

    @PostMapping("/tools/{name}/invoke")
    public ResponseEntity<Map<String, Object>> invoke(@PathVariable String name,
                                                       @RequestBody(required = false) Map<String, Object> body) {
        Tool tool = agentService.baseToolRegistry().getTool(name);
        if (tool == null) {
            return ResponseEntity.notFound().build();
        }
        long started = System.currentTimeMillis();
        String output;
        try {
            String args = mapper.writeValueAsString(body == null ? Map.of() : body);
            output = tool.invoke(args);
        } catch (Exception e) {
            output = "{\"error\":\"" + (e.getMessage() == null ? "调用失败" : e.getMessage().replace("\"", "'")) + "\"}";
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("tool", name);
        result.put("output", output);
        result.put("latencyMs", System.currentTimeMillis() - started);
        return ResponseEntity.ok(result);
    }

    private Object parseJson(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return mapper.readValue(raw, Object.class);
        } catch (Exception e) {
            return raw;
        }
    }
}
