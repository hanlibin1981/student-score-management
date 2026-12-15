package com.score.service;

import java.math.BigDecimal;
import java.util.List;

public record ParsedScoreSheet(String studentName, String examName,
                               List<ParsedSubject> subjects,
                               BigDecimal totalScore, Integer classRank, Integer gradeRank) {
}
