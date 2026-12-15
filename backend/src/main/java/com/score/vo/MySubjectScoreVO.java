package com.score.vo;

import java.math.BigDecimal;

public record MySubjectScoreVO(Long courseId, String courseName, BigDecimal score,
                               Integer fullScore, Integer classRank, Integer gradeRank) {
}
