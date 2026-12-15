package com.score.vo;

import java.math.BigDecimal;
import java.util.List;

public record ImportImageResultVO(String fileName, boolean success, String error,
                                  String examName, Long sessionId, String sessionName,
                                  Long studentId, String studentName,
                                  List<StudentCandidateVO> studentCandidates,
                                  List<ImportSubjectVO> subjects,
                                  BigDecimal totalScore, Integer classRank, Integer gradeRank,
                                  List<String> warnings) {

    public static ImportImageResultVO failure(String fileName, String error) {
        return new ImportImageResultVO(fileName, false, error, null, null, null,
                null, null, List.of(), List.of(), null, null, null, List.of());
    }
}
