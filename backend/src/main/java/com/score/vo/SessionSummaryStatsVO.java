package com.score.vo;

import java.math.BigDecimal;

public record SessionSummaryStatsVO(long studentCount, BigDecimal avgTotal,
                                    BigDecimal maxTotal, BigDecimal minTotal) {
}
