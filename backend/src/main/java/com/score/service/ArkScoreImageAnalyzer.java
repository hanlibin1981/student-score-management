package com.score.service;

import com.score.config.AiProperties;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Optional;

@Component
@RequiredArgsConstructor
public class ArkScoreImageAnalyzer implements ScoreImageAnalyzer {

    private static final String SYSTEM_PROMPT =
            "你是严谨的成绩单 OCR 助手。只提取图片中明确出现的信息，不要猜测。";
    private static final String USER_PROMPT = """
            提取 studentName、examName、subjects[{courseName,score,classRank,gradeRank}]、
            totalScore、classRank、gradeRank。只输出 JSON，缺失字段用 null。
            """;
    private static final int MAX_TOKENS = 1200;

    private final AiProperties properties;
    private final ArkChatClient chatClient;
    private final ScoreSheetParser parser;

    @Override
    public Optional<ParsedScoreSheet> analyze(byte[] image, String mimeType) {
        if (image == null || image.length == 0 || !properties.configured()) {
            return Optional.empty();
        }
        String base64 = Base64.getEncoder().encodeToString(image);
        String dataUri = "data:" + mimeType + ";base64," + base64;
        List<Map<String, Object>> messages = List.of(
                Map.of("role", "system", "content", SYSTEM_PROMPT),
                Map.of("role", "user", "content", List.of(
                        Map.of("type", "image_url",
                                "image_url", Map.of("url", dataUri)),
                        Map.of("type", "text", "text", USER_PROMPT))));
        return chatClient.complete(messages, MAX_TOKENS, true).flatMap(parser::parse);
    }
}
