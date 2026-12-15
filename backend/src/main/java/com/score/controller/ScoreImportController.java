package com.score.controller;

import com.score.common.Result;
import com.score.dto.ScoreImportConfirmRequest;
import com.score.service.ScoreImportService;
import com.score.vo.ImportImageResultVO;
import com.score.vo.ScoreImportResultVO;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

@RestController
@RequestMapping("/api/scores/import")
@RequiredArgsConstructor
public class ScoreImportController {

    private final ScoreImportService importService;

    @PostMapping(value = "/analyze", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @PreAuthorize("hasRole('ADMIN')")
    public Result<ImportImageResultVO> analyze(
            @RequestParam("file") MultipartFile file,
            @RequestParam(required = false) Long defaultSessionId) {
        return Result.ok(importService.analyze(file, defaultSessionId));
    }

    @PostMapping("/confirm")
    @PreAuthorize("hasRole('ADMIN')")
    public Result<ScoreImportResultVO> confirm(
            @Valid @RequestBody ScoreImportConfirmRequest request) {
        return Result.ok(importService.confirm(request));
    }
}
