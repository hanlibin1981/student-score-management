package com.score.service;

import java.math.BigDecimal;

public record ParsedSubject(String courseName, BigDecimal score,
                            Integer classRank, Integer gradeRank) {
}
