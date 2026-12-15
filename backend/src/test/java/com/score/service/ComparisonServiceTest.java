package com.score.service;

import com.score.vo.ComparisonSubjectVO;
import com.score.vo.MyComparisonVO;
import com.score.vo.MyExamResultVO;
import com.score.vo.MySubjectScoreVO;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class ComparisonServiceTest {

    private final ComparisonService service = new ComparisonService();

    @Test
    void comparesTotalsSubjectsAndRanks() {
        MyExamResultVO base = new MyExamResultVO(10L, "2026年10月月考",
                LocalDate.of(2026, 10, 31), new BigDecimal("414.5"), 18, null,
                List.of(new MySubjectScoreVO(5L, "语文", new BigDecimal("101"), 150, 33, 214),
                        new MySubjectScoreVO(6L, "数学", new BigDecimal("73"), 150, 16, 213)));
        MyExamResultVO target = new MyExamResultVO(4L, "2026年11月月考",
                LocalDate.of(2026, 11, 30), new BigDecimal("444.5"), 10, 11,
                List.of(new MySubjectScoreVO(5L, "语文", new BigDecimal("99"), 150, 31, 201),
                        new MySubjectScoreVO(7L, "英语", new BigDecimal("84.5"), 150, 20, 90)));

        MyComparisonVO result = service.compare(base, target);

        assertThat(result.totalDelta()).isEqualByComparingTo("30.0");
        assertThat(result.classRankDelta()).isEqualTo(8);
        assertThat(result.gradeRankDelta()).isNull();
        assertThat(result.subjects()).hasSize(3);

        ComparisonSubjectVO chinese = result.subjects().get(0);
        assertThat(chinese.courseName()).isEqualTo("语文");
        assertThat(chinese.baseRate()).isEqualByComparingTo("67.3");
        assertThat(chinese.targetRate()).isEqualByComparingTo("66.0");
        assertThat(chinese.rateDelta()).isEqualByComparingTo("-1.3");
        assertThat(chinese.classRankDelta()).isEqualTo(2);
        assertThat(chinese.gradeRankDelta()).isEqualTo(13);

        ComparisonSubjectVO math = result.subjects().get(1);
        assertThat(math.courseName()).isEqualTo("数学");
        assertThat(math.targetScore()).isNull();
        assertThat(math.rateDelta()).isNull();

        ComparisonSubjectVO english = result.subjects().get(2);
        assertThat(english.courseName()).isEqualTo("英语");
        assertThat(english.baseScore()).isNull();
        assertThat(english.rateDelta()).isNull();
    }
}
