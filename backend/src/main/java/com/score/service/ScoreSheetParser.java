package com.score.service;

import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

@Component
public class ScoreSheetParser {

    private final ObjectMapper objectMapper;

    public ScoreSheetParser(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    public Optional<ParsedScoreSheet> parse(String content) {
        if (content == null || content.isBlank()) {
            return Optional.empty();
        }
        try {
            JsonNode root = objectMapper.readTree(stripFences(content));
            if (root == null || !root.isObject()) {
                return Optional.empty();
            }
            List<ParsedSubject> subjects = parseSubjects(
                    first(root, "subjects", "各科分数", "科目", "scores"));
            if (subjects.isEmpty()) {
                subjects = parseFlatSubjects(root);
            }
            if (subjects.isEmpty()) {
                return Optional.empty();
            }
            return Optional.of(new ParsedScoreSheet(
                    text(root, "studentName", "姓名", "name"),
                    text(root, "examName", "考试名称", "考试"),
                    subjects,
                    decimal(first(root, "totalScore", "总分", "总分-得分", "total")),
                    integer(first(root, "classRank", "班级排名", "班次", "总分-班次")),
                    integer(first(root, "gradeRank", "年级排名", "级次", "总分-级次"))));
        } catch (RuntimeException e) {
            return Optional.empty();
        }
    }

    private List<ParsedSubject> parseSubjects(JsonNode node) {
        List<ParsedSubject> subjects = new ArrayList<>();
        if (node == null || node.isNull()) {
            return subjects;
        }
        if (node.isArray()) {
            for (int i = 0; i < node.size(); i++) {
                ParsedSubject subject = parseSubject(node.get(i), null);
                if (subject != null) {
                    subjects.add(subject);
                }
            }
        } else if (node.isObject()) {
            for (Map.Entry<String, JsonNode> entry : node.properties()) {
                ParsedSubject subject = parseSubject(entry.getValue(), entry.getKey());
                if (subject != null) {
                    subjects.add(subject);
                }
            }
        }
        return subjects;
    }

    private ParsedSubject parseSubject(JsonNode node, String fallbackName) {
        if (node == null || node.isNull()) {
            return null;
        }
        if (node.isNumber() || node.isString()) {
            BigDecimal score = decimal(node);
            return fallbackName == null || score == null
                    ? null : new ParsedSubject(fallbackName, score, null, null);
        }
        if (!node.isObject()) {
            return null;
        }
        String name = text(node, "courseName", "name", "科目", "课程");
        if (name == null) {
            name = fallbackName;
        }
        if (name == null || name.isBlank()) {
            return null;
        }
        return new ParsedSubject(name,
                decimal(first(node, "score", "得分")),
                integer(first(node, "classRank", "班级排名", "班次")),
                integer(first(node, "gradeRank", "年级排名", "级次")));
    }

    private List<ParsedSubject> parseFlatSubjects(JsonNode root) {
        List<ParsedSubject> subjects = new ArrayList<>();
        for (Map.Entry<String, JsonNode> entry : root.properties()) {
            String key = entry.getKey();
            if (!key.endsWith("得分") || key.startsWith("总分")) {
                continue;
            }
            String name = key.replaceAll("[-－]?得分$", "").trim();
            BigDecimal score = decimal(entry.getValue());
            if (!name.isBlank() && score != null) {
                subjects.add(new ParsedSubject(name, score, null, null));
            }
        }
        return subjects;
    }

    private JsonNode first(JsonNode node, String... keys) {
        for (String key : keys) {
            JsonNode value = node.get(key);
            if (value != null && !value.isNull()) {
                return value;
            }
        }
        return null;
    }

    private String text(JsonNode node, String... keys) {
        JsonNode value = first(node, keys);
        if (value == null) {
            return null;
        }
        String text = value.asString();
        return text == null || text.isBlank() ? null : text.trim();
    }

    private BigDecimal decimal(JsonNode node) {
        if (node == null || node.isNull()) {
            return null;
        }
        if (node.isNumber()) {
            return node.decimalValue();
        }
        String text = node.asString()
                .replace("分", "")
                .replace(",", "")
                .replaceAll("[^0-9.\\-]", "")
                .trim();
        if (text.isEmpty()) {
            return null;
        }
        try {
            return new BigDecimal(text);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private Integer integer(JsonNode node) {
        BigDecimal value = decimal(node);
        return value == null ? null : value.intValue();
    }

    private String stripFences(String content) {
        String text = content.trim();
        if (text.startsWith("```")) {
            text = text.replaceFirst("^```(?:json)?\\s*", "");
            text = text.replaceFirst("\\s*```$", "");
        }
        return text.trim();
    }
}
