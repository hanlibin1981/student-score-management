package com.score.vo;

import java.time.LocalDate;
import java.util.List;

public record SessionScoreVO(Long sessionId, String examName, LocalDate examDate,
                             List<SessionExamVO> exams, List<SessionScoreRowVO> rows) {
}
