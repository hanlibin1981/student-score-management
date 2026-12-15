package com.score.vo;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

public record MyExamResultVO(Long sessionId, String examName, LocalDate examDate,
                             BigDecimal totalScore, Integer classRank, Integer gradeRank,
                             List<MySubjectScoreVO> subjects) {
}
