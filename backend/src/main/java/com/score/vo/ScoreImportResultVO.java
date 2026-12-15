package com.score.vo;

import java.util.List;

public record ScoreImportResultVO(int importedRows, int importedScores,
                                  int createdCourses, int createdExams,
                                  List<Long> sessionIds) {
}
