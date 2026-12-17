package com.nageoffer.ai.tinyagent.controller;

import com.nageoffer.ai.tinyagent.store.RuntimeStore;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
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

@RestController
@RequestMapping("/api/knowledge")
public class KnowledgeController {

    private static final String[] KEYWORDS = {
            "退货", "退款", "保修", "拆封", "无理由", "回充", "故障", "扫地机",
            "耳机", "音箱", "搭配", "续航", "价格", "预算", "到账", "签收", "电池"};

    private final RuntimeStore store;

    public KnowledgeController(RuntimeStore store) {
        this.store = store;
    }

    @GetMapping("/docs")
    public Map<String, Object> docs() {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("docs", store.listKnowledgeDocs());
        return result;
    }

    @PostMapping("/docs")
    public ResponseEntity<Map<String, Object>> upload(@RequestBody Map<String, Object> body) {
        String source = body.get("source") == null ? "" : body.get("source").toString().trim();
        String content = body.get("content") == null ? "" : body.get("content").toString();
        if (source.isBlank() || content.isBlank()) {
            Map<String, Object> error = new LinkedHashMap<>();
            error.put("error", "文件名和内容不能为空");
            return ResponseEntity.badRequest().body(error);
        }
        if (!source.endsWith(".txt") && !source.endsWith(".md")) {
            source = source + ".txt";
        }
        store.removeKnowledgeDoc(source);
        store.addKnowledgeDoc(source, content);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("doc", store.findKnowledgeDoc(source));
        result.put("message", "文档已上传并完成分段索引");
        return ResponseEntity.ok(result);
    }

    @DeleteMapping("/docs/{source}")
    public Map<String, Object> delete(@PathVariable String source) {
        store.removeKnowledgeDoc(source);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("ok", true);
        return result;
    }

    @PostMapping("/search")
    public Map<String, Object> search(@RequestBody Map<String, Object> body) {
        String query = body.get("query") == null ? "" : body.get("query").toString().trim();
        int topK = body.get("topK") == null ? 3 : Integer.parseInt(body.get("topK").toString());

        List<String> grams = new ArrayList<>();
        for (int i = 0; i < query.length() - 1; i++) {
            grams.add(query.substring(i, i + 2));
        }
        List<String> hitKeywords = new ArrayList<>();
        for (String keyword : KEYWORDS) {
            if (query.contains(keyword)) {
                hitKeywords.add(keyword);
            }
        }
        List<Map<String, Object>> scored = new ArrayList<>();
        for (Map<String, Object> doc : store.listKnowledgeDocs()) {
            String source = String.valueOf(doc.get("source"));
            Object chunks = doc.get("chunks");
            if (!(chunks instanceof List<?> list)) {
                continue;
            }
            for (Object item : list) {
                if (!(item instanceof Map<?, ?> chunk)) {
                    continue;
                }
                String content = String.valueOf(chunk.get("content"));
                double score = 0;
                for (int i = 0; i < grams.size(); i++) {
                    if (content.contains(grams.get(i))) {
                        score += 1 - i * 0.01;
                    }
                }
                for (String keyword : hitKeywords) {
                    if (content.contains(keyword)) {
                        score += 2.2;
                    }
                }
                if (source.contains("退货") && query.matches(".*(退|拆封|无理由).*")) {
                    score += 2;
                }
                if (source.contains("保修") && query.contains("保修")) {
                    score += 2;
                }
                if (source.contains("故障") && query.matches(".*(不回充|回充|故障|排查).*")) {
                    score += 2;
                }
                if (query.contains("扫地机") && source.contains("扫地机")) {
                    score += 1.5;
                }
                Map<String, Object> entry = new LinkedHashMap<>();
                entry.put("id", chunk.get("id"));
                entry.put("source", source);
                entry.put("content", content);
                entry.put("raw", score);
                scored.add(entry);
            }
        }
        double max = 1;
        for (Map<String, Object> entry : scored) {
            max = Math.max(max, (Double) entry.get("raw"));
        }
        scored.removeIf(entry -> (Double) entry.get("raw") <= 0);
        scored.sort((a, b) -> Double.compare((Double) b.get("raw"), (Double) a.get("raw")));
        List<Map<String, Object>> candidates = new ArrayList<>();
        for (Map<String, Object> entry : scored.subList(0, Math.min(topK, scored.size()))) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("id", entry.get("id"));
            item.put("source", entry.get("source"));
            item.put("content", entry.get("content"));
            item.put("score", String.format("%.2f", Math.min(0.97, 0.55 + (Double) entry.get("raw") / max * 0.4)));
            candidates.add(item);
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("query", query);
        result.put("candidates", candidates);
        return result;
    }
}
