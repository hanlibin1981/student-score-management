package com.score.dto;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import lombok.Data;

import java.math.BigDecimal;

@Data
public class ScoreResultItem {
    @NotNull(message = "学生不能为空")
    private Long studentId;

    @NotNull(message = "考试场次不能为空")
    private Long sessionId;

    @DecimalMin(value = "0", message = "总分不能为负数")
    private BigDecimal totalScore;

    @Min(value = 1, message = "班级排名不能小于 1")
    private Integer classRank;

    @Min(value = 1, message = "年级排名不能小于 1")
    private Integer gradeRank;
}
