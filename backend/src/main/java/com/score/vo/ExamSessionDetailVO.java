package com.score.vo;

import java.time.LocalDate;
import java.util.List;

public record ExamSessionDetailVO(Long id, String name, LocalDate examDate,
                                  List<ExamDetailVO> exams) {
}
