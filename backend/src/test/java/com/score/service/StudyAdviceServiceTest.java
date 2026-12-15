package com.score.service;

import com.score.config.AiProperties;
import com.score.vo.ExamSnapshotVO;
import com.score.vo.MyComparisonVO;
import com.score.vo.StudyAdviceVO;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

class StudyAdviceServiceTest {

    private final RuleAdviceGenerator rules = new RuleAdviceGenerator();
    private final MyComparisonVO comparison = new MyComparisonVO(
            new ExamSnapshotVO(10L, "基准", null, null, null, null),
            new ExamSnapshotVO(4L, "对比", null, null, null, null),
            null, null, null, List.of());

    @Test
    void usesAiAndCachesResult() {
        AiProperties properties = new AiProperties();
        StudyAdviceService service = new StudyAdviceService(
                c -> Optional.of(List.of("AI 建议一", "AI 建议二")), rules, properties);

        StudyAdviceVO first = service.advice(1L, comparison);
        StudyAdviceVO second = service.advice(1L, comparison);

        assertThat(first.source()).isEqualTo("AI");
        assertThat(first.cached()).isFalse();
        assertThat(second.cached()).isTrue();
        assertThat(second.suggestions()).containsExactly("AI 建议一", "AI 建议二");
    }

    @Test
    void fallsBackToRulesWhenAiEmpty() {
        AiProperties properties = new AiProperties();
        StudyAdviceService service = new StudyAdviceService(
                c -> Optional.empty(), rules, properties);

        StudyAdviceVO advice = service.advice(1L, comparison);

        assertThat(advice.source()).isEqualTo("RULE");
        assertThat(advice.suggestions()).isNotEmpty();
        assertThat(advice.note()).contains("未配置 AI");
    }

    @Test
    void fallsBackWhenGeneratorThrows() {
        AiProperties properties = new AiProperties();
        properties.setApiKey("test-key");
        StudyAdviceService service = new StudyAdviceService(
                c -> {
                    throw new IllegalStateException("boom");
                }, rules, properties);

        StudyAdviceVO advice = service.advice(1L, comparison);

        assertThat(advice.source()).isEqualTo("RULE");
        assertThat(advice.note()).contains("AI 建议暂不可用");
    }
}
