package com.score.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import lombok.Data;

import java.util.List;

@Data
public class ScoreImportConfirmRequest {
    @Valid
    @NotEmpty(message = "没有需要导入的成绩")
    private List<ScoreImportRowRequest> rows;
}
