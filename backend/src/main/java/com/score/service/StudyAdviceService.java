package com.score.service;

import com.score.config.AiProperties;
import com.score.vo.MyComparisonVO;
import com.score.vo.StudyAdviceVO;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

@Service
@RequiredArgsConstructor
public class StudyAdviceService {

    private final AdviceGenerator adviceGenerator;
    private final RuleAdviceGenerator ruleAdviceGenerator;
    private final AiProperties properties;
    private final Map<String, CachedAdvice> cache = new ConcurrentHashMap<>();

    public StudyAdviceVO advice(Long studentId, MyComparisonVO comparison) {
        String key = studentId + ":" + comparison.base().sessionId()
                + ":" + comparison.target().sessionId();
        Instant now = Instant.now();

        CachedAdvice cached = cache.get(key);
        if (cached != null && cached.expiresAt().isAfter(now)) {
            StudyAdviceVO value = cached.advice();
            return new StudyAdviceVO(value.source(), value.suggestions(),
                    value.generatedAt(), true, value.note());
        }
        cache.remove(key);

        Optional<List<String>> ai;
        try {
            ai = adviceGenerator.generate(comparison);
        } catch (RuntimeException e) {
            ai = Optional.empty();
        }

        StudyAdviceVO advice;
        if (ai.isPresent()) {
            advice = new StudyAdviceVO("AI", ai.get(), now, false, null);
        } else {
            String note = properties.configured()
                    ? "AI 建议暂不可用，已使用规则建议"
                    : "未配置 AI，已使用规则建议";
            advice = new StudyAdviceVO("RULE", ruleAdviceGenerator.generate(comparison),
                    now, false, note);
        }

        cache.put(key, new CachedAdvice(advice,
                now.plus(Duration.ofMinutes(properties.getCacheMinutes()))));
        return advice;
    }

    private record CachedAdvice(StudyAdviceVO advice, Instant expiresAt) {
    }
}
