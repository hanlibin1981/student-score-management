package com.score.vo;

import java.math.BigDecimal;

public record ImportSubjectVO(String courseName, Long courseId, Long examId, Integer fullScore,
                              BigDecimal score, Integer classRank, Integer gradeRank,
                              boolean matched, boolean autoCreate) {
}
