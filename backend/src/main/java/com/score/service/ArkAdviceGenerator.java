package com.score.service;

import com.score.config.AiProperties;
import com.score.vo.ComparisonSubjectVO;
import com.score.vo.MyComparisonVO;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;

@Component
@RequiredArgsConstructor
public class ArkAdviceGenerator implements AdviceGenerator {

    private static final String SYSTEM_PROMPT = """
            你是一位高中学习规划老师。根据两次考试的各科得分率和排名变化，给出 3 条具体、可执行、按优先级排序的改进建议。
            要求：中文；每条不超过 60 字；只输出建议列表，不要寒暄；不要提及学生姓名或任何个人信息。
            """;

    private final AiProperties properties;
    private final ArkChatClient chatClient;

    @Override
    public Optional<List<String>> generate(MyComparisonVO comparison) {
        if (!properties.configured()) {
            return Optional.empty();
        }
        List<Map<String, Object>> messages = List.of(
                Map.of("role", "system", "content", SYSTEM_PROMPT),
                Map.of("role", "user", "content", userPrompt(comparison)));
        return chatClient.complete(messages, properties.getMaxTokens(), false)
                .flatMap(this::parseSuggestions);
    }

    String userPrompt(MyComparisonVO comparison) {
        StringBuilder prompt = new StringBuilder();
        prompt.append("基准考试：").append(comparison.base().examName())
                .append("（").append(comparison.base().examDate()).append("）\n");
        prompt.append("对比考试：").append(comparison.target().examName())
                .append("（").append(comparison.target().examDate()).append("）\n");
        prompt.append("总分：").append(value(comparison.base().totalScore()))
                .append(" -> ").append(value(comparison.target().totalScore()))
                .append("（").append(signed(comparison.totalDelta())).append("）\n");
        prompt.append("班级排名：").append(value(comparison.base().classRank()))
                .append(" -> ").append(value(comparison.target().classRank()))
                .append("（").append(signed(comparison.classRankDelta())).append("）\n");
        prompt.append("年级排名：").append(value(comparison.base().gradeRank()))
                .append(" -> ").append(value(comparison.target().gradeRank()))
                .append("（").append(signed(comparison.gradeRankDelta())).append("）\n");
        prompt.append("科目数据：\n");
        for (ComparisonSubjectVO subject : comparison.subjects()) {
            prompt.append("- ").append(subject.courseName())
                    .append("：得分率 ").append(value(subject.baseRate())).append("% -> ")
                    .append(value(subject.targetRate())).append("%（")
                    .append(signed(subject.rateDelta())).append("）")
                    .append("；班级排名 ").append(value(subject.baseClassRank()))
                    .append(" -> ").append(value(subject.targetClassRank()))
                    .append("（").append(signed(subject.classRankDelta())).append("）")
                    .append("；年级排名 ").append(value(subject.baseGradeRank()))
                    .append(" -> ").append(value(subject.targetGradeRank()))
                    .append("（").append(signed(subject.gradeRankDelta())).append("）\n");
        }
        return prompt.toString();
    }

    Optional<List<String>> parseSuggestions(String content) {
        if (content == null || content.isBlank()) {
            return Optional.empty();
        }
        List<String> lines = Arrays.stream(content.split("\\R"))
                .map(String::trim)
                .map(line -> line.replaceFirst("^\\s*(?:[-*•]|\\d+[.、)])\\s*", ""))
                .filter(line -> !line.isBlank())
                .limit(3)
                .toList();
        return lines.isEmpty() ? Optional.empty() : Optional.of(lines);
    }

    private String value(Object value) {
        return value == null ? "—" : String.valueOf(value);
    }

    private String signed(Object value) {
        if (value == null) {
            return "—";
        }
        if (value instanceof Number number && number.doubleValue() > 0) {
            return "+" + value;
        }
        return String.valueOf(value);
    }
}
