package com.score.dto;

import jakarta.validation.constraints.NotNull;
import lombok.Data;

import java.math.BigDecimal;

@Data
public class ScoreImportSubjectRequest {
    @NotNull(message = "请选择科目")
    private Long courseId;

    @NotNull(message = "分数不能为空")
    private BigDecimal score;

    private Integer classRank;
    private Integer gradeRank;
}
