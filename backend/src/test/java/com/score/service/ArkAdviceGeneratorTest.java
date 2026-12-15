package com.score.service;

import com.score.config.AiProperties;
import com.score.vo.ComparisonSubjectVO;
import com.score.vo.ExamSnapshotVO;
import com.score.vo.MyComparisonVO;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

class ArkAdviceGeneratorTest {

    private final AiProperties properties = new AiProperties();
    private final ArkAdviceGenerator generator =
            new ArkAdviceGenerator(properties, new ArkChatClient(properties));

    @Test
    void stripsListPrefixesAndLimitsToThree() {
        Optional<List<String>> result = generator.parseSuggestions(
                "1. 第一条建议\n- 第二条建议\n* 第三条建议\n第四条不应出现");

        assertThat(result).isPresent();
        assertThat(result.get()).containsExactly("第一条建议", "第二条建议", "第三条建议");
    }

    @Test
    void blankResponseIsEmpty() {
        assertThat(generator.parseSuggestions("  \n ")).isEmpty();
        assertThat(generator.parseSuggestions(null)).isEmpty();
    }

    @Test
    void promptContainsScoresButNoPersonalData() {
        MyComparisonVO comparison = new MyComparisonVO(
                new ExamSnapshotVO(10L, "2026年10月月考", null, new BigDecimal("414.5"), 18, null),
                new ExamSnapshotVO(4L, "2026年11月月考", null, new BigDecimal("444.5"), 10, 11),
                new BigDecimal("30.0"), 8, null,
                List.of(new ComparisonSubjectVO(5L, "语文",
                        new BigDecimal("101"), 150, new BigDecimal("67.3"),
                        new BigDecimal("99"), 150, new BigDecimal("66.0"),
                        new BigDecimal("-1.3"), 33, 31, 2, 214, 201, 13)));

        String prompt = generator.userPrompt(comparison);

        assertThat(prompt).contains("2026年10月月考").contains("语文").contains("67.3");
        assertThat(prompt).doesNotContain("韩思彤").doesNotContain("HST2026001");
    }
}
