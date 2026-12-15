package com.score.service;

import com.score.vo.ComparisonSubjectVO;
import com.score.vo.ExamSnapshotVO;
import com.score.vo.MyComparisonVO;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class RuleAdviceGeneratorTest {

    private final RuleAdviceGenerator generator = new RuleAdviceGenerator();

    private ComparisonSubjectVO subject(long id, String name, String baseRate,
                                        String targetRate, String rateDelta) {
        return new ComparisonSubjectVO(id, name, null, null, new BigDecimal(baseRate),
                null, null, new BigDecimal(targetRate), new BigDecimal(rateDelta),
                null, null, null, null, null, null);
    }

    private MyComparisonVO comparison(List<ComparisonSubjectVO> subjects,
                                      Integer classRankDelta, Integer gradeRankDelta) {
        return new MyComparisonVO(
                new ExamSnapshotVO(10L, "基准", null, null, null, null),
                new ExamSnapshotVO(4L, "对比", null, null, null, null),
                null, classRankDelta, gradeRankDelta, subjects);
    }

    @Test
    void picksDeclineWeakAndImprovementInPriorityOrder() {
        MyComparisonVO comparison = comparison(List.of(
                subject(6, "数学", "48.7", "33.3", "-15.3"),
                subject(7, "英语", "42.3", "56.3", "14.0"),
                subject(9, "地理", "49.0", "70.0", "21.0")), 8, null);

        List<String> advice = generator.generate(comparison);

        assertThat(advice).hasSize(3);
        assertThat(advice.get(0)).contains("数学").contains("下降");
        assertThat(advice.get(1)).contains("英语").contains("基础");
        assertThat(advice.get(2)).contains("地理").contains("提升");
    }

    @Test
    void mentionsRankDropWhenNoSubjectRule() {
        MyComparisonVO comparison = comparison(List.of(
                subject(6, "数学", "80.0", "79.0", "-1.0")), -8, -12);

        List<String> advice = generator.generate(comparison);

        assertThat(advice).hasSize(1);
        assertThat(advice.get(0)).contains("排名下滑");
    }

    @Test
    void fallsBackToStableMessage() {
        MyComparisonVO comparison = comparison(List.of(
                subject(6, "数学", "80.0", "81.0", "1.0")), 1, null);

        List<String> advice = generator.generate(comparison);

        assertThat(advice).hasSize(1);
        assertThat(advice.get(0)).contains("整体稳定");
    }
}
