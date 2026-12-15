package com.score.vo;

import java.time.LocalDate;
import java.util.List;

public record SessionSummaryVO(Long sessionId, String examName, LocalDate examDate,
                               SessionSummaryStatsVO stats, List<SessionSummaryRowVO> rows) {
}
