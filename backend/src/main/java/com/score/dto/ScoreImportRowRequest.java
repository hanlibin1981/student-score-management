package com.score.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import lombok.Data;

import java.math.BigDecimal;
import java.util.List;

@Data
public class ScoreImportRowRequest {
    @NotNull(message = "请选择考试场次")
    private Long sessionId;

    @NotNull(message = "请选择学生")
    private Long studentId;

    @Valid
    @NotEmpty(message = "至少导入一科成绩")
    private List<ScoreImportSubjectRequest> subjects;

    private BigDecimal totalScore;
    private Integer classRank;
    private Integer gradeRank;
}
