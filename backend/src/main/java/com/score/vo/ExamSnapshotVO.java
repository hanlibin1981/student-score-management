package com.score.vo;

import java.math.BigDecimal;
import java.time.LocalDate;

public record ExamSnapshotVO(Long sessionId, String examName, LocalDate examDate,
                             BigDecimal totalScore, Integer classRank, Integer gradeRank) {

    public static ExamSnapshotVO from(MyExamResultVO result) {
        return new ExamSnapshotVO(result.sessionId(), result.examName(), result.examDate(),
                result.totalScore(), result.classRank(), result.gradeRank());
    }
}
