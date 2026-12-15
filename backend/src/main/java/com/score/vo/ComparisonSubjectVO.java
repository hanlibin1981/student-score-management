package com.score.vo;

import java.math.BigDecimal;

public record ComparisonSubjectVO(
        Long courseId, String courseName,
        BigDecimal baseScore, Integer baseFullScore, BigDecimal baseRate,
        BigDecimal targetScore, Integer targetFullScore, BigDecimal targetRate,
        BigDecimal rateDelta,
        Integer baseClassRank, Integer targetClassRank, Integer classRankDelta,
        Integer baseGradeRank, Integer targetGradeRank, Integer gradeRankDelta) {
}
