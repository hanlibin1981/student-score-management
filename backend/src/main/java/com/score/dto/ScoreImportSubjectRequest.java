package com.score.dto;

import jakarta.validation.constraints.NotNull;
import lombok.Data;

import java.math.BigDecimal;

@Data
public class ScoreImportSubjectRequest {
    private Long courseId;
    private String courseName;

    @NotNull(message = "分数不能为空")
    private BigDecimal score;

    private Integer fullScore;
    private Integer classRank;
    private Integer gradeRank;
}
