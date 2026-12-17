package com.nageoffer.ai.tinyagent.controller;

import com.nageoffer.ai.tinyagent.store.RuntimeStore;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

@RestController
@RequestMapping("/api")
public class MonitorController {

    private static final Map<String, String> INTENT_LABELS = Map.of(
            "refund", "退款售后",
            "compare", "商品对比",
            "bundle", "搭配推荐",
            "logistics", "物流查询",
            "knowledge", "知识咨询",
            "general", "通用咨询");

    private final RuntimeStore store;

    public MonitorController(RuntimeStore store) {
        this.store = store;
    }

    @GetMapping("/traces")
    public Map<String, Object> traces() {
        List<Map<String, Object>> traces = store.listTraces();
        traces.sort(Comparator.comparing((Map<String, Object> t) -> String.valueOf(t.get("startedAt"))).reversed());
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("traces", traces);
        return result;
    }

    @GetMapping("/traces/{traceId}")
    public ResponseEntity<Map<String, Object>> trace(@PathVariable String traceId) {
        Map<String, Object> trace = store.getTrace(traceId);
        return trace == null ? ResponseEntity.notFound().build() : ResponseEntity.ok(trace);
    }

    @GetMapping("/monitor/overview")
    public Map<String, Object> overview() {
        List<Map<String, Object>> traces = store.listTraces();
        traces.sort(Comparator.comparing((Map<String, Object> t) -> String.valueOf(t.get("startedAt"))).reversed());

        int total = traces.size();
        long success = traces.stream().filter(t -> "success".equals(t.get("status"))).count();
        long totalLatency = 0;
        long tokens = 0;
        Map<String, Integer> intentCount = new LinkedHashMap<>();
        Map<String, Integer> toolCount = new LinkedHashMap<>();
        Map<String, Long> dayLatencySum = new TreeMap<>();
        Map<String, Integer> dayConv = new TreeMap<>();
        DateTimeFormatter dayFmt = DateTimeFormatter.ofPattern("MM-dd");
        ZoneId zone = ZoneId.systemDefault();
        LocalDate today = LocalDate.now(zone);
        Map<String, Integer> dayIndex = new LinkedHashMap<>();
        for (int i = 6; i >= 0; i--) {
            dayIndex.put(today.minusDays(i).format(dayFmt), 0);
        }

        for (Map<String, Object> trace : traces) {
            Object latency = trace.get("latencyMs");
            long lat = latency instanceof Number n ? n.longValue() : 0;
            totalLatency += lat;
            Object answer = trace.get("answer");
            Object question = trace.get("question");
            tokens += (long) Math.ceil(((answer == null ? "" : answer.toString()).length()
                    + (question == null ? "" : question.toString()).length()) * 1.5);
            intentCount.merge(String.valueOf(trace.get("intent")), 1, Integer::sum);
            String dayKey = null;
            try {
                LocalDate date = Instant.parse(String.valueOf(trace.get("startedAt"))).atZone(zone).toLocalDate();
                dayKey = date.format(dayFmt);
            } catch (Exception ignored) {
            }
            if (dayKey != null) {
                dayConv.merge(dayKey, 1, Integer::sum);
                dayLatencySum.merge(dayKey, lat, Long::sum);
                if (dayIndex.containsKey(dayKey)) {
                    dayIndex.put(dayKey, dayIndex.get(dayKey) + 1);
                }
            }
            Object events = trace.get("events");
            if (events instanceof List<?> list) {
                for (Object item : list) {
                    if (item instanceof Map<?, ?> ev && "action".equals(ev.get("type"))
                            && !"running".equals(ev.get("status"))) {
                        toolCount.merge(String.valueOf(ev.get("tool")), 1, Integer::sum);
                    }
                }
            }
        }

        List<String> days = new ArrayList<>();
        List<Integer> convs = new ArrayList<>();
        List<Long> latencySeries = new ArrayList<>();
        for (String day : dayIndex.keySet()) {
            days.add(day);
            convs.add(dayConv.getOrDefault(day, 0));
            long count = dayConv.getOrDefault(day, 0);
            latencySeries.add(count == 0 ? 0 : dayLatencySum.getOrDefault(day, 0L) / count);
        }

        List<Map<String, Object>> intents = new ArrayList<>();
        intentCount.forEach((key, value) -> {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("name", INTENT_LABELS.getOrDefault(key, key));
            item.put("value", value);
            intents.add(item);
        });
        List<Map<String, Object>> tools = new ArrayList<>();
        toolCount.forEach((key, value) -> {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("name", key);
            item.put("value", value);
            tools.add(item);
        });

        Map<String, Object> kpi = new LinkedHashMap<>();
        kpi.put("todayConvs", dayConv.getOrDefault(today.format(dayFmt), 0));
        kpi.put("totalConvs", total);
        kpi.put("avgLatency", total == 0 ? 0 : totalLatency / total);
        kpi.put("successRate", total == 0 ? 0 : Math.round(success * 1000.0 / total) / 10.0);
        kpi.put("tokens", tokens);

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("kpi", kpi);
        result.put("days", days);
        result.put("convs", convs);
        result.put("latency", latencySeries);
        result.put("intents", intents);
        result.put("tools", tools);
        result.put("traces", traces.size() > 50 ? traces.subList(0, 50) : traces);
        return result;
    }
}
