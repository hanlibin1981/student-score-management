package com.score.dto;

import jakarta.validation.Valid;
import lombok.Data;

import java.util.List;

@Data
public class ScoreBatchRequest {
    @Valid
    private List<ScoreItem> items;

    @Valid
    private List<ScoreResultItem> results;
}
