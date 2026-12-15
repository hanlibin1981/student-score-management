package com.score.vo;

import java.math.BigDecimal;

public record SessionSummaryRowVO(String studentNo, String name, String className,
                                  BigDecimal totalScore, Integer classRank, Integer gradeRank) {
}
