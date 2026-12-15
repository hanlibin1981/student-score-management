package com.score.dto;

import jakarta.validation.constraints.NotNull;
import lombok.Data;

@Data
public class AdviceRequest {
    @NotNull(message = "请选择基准考试")
    private Long baseSessionId;

    @NotNull(message = "请选择对比考试")
    private Long targetSessionId;
}
