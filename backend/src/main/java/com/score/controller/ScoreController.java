package com.score.controller;

import com.score.common.Result;
import com.score.dto.AdviceRequest;
import com.score.dto.ScoreBatchRequest;
import com.score.service.ScoreService;
import com.score.vo.ExamScoreRowVO;
import com.score.vo.MyComparisonVO;
import com.score.vo.MyCourseVO;
import com.score.vo.MyExamResultVO;
import com.score.vo.ScoreDeleteResultVO;
import com.score.vo.SessionScoreVO;
import com.score.vo.StudyAdviceVO;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/scores")
@RequiredArgsConstructor
public class ScoreController {

    private final ScoreService scoreService;

    @GetMapping
    @PreAuthorize("hasAnyRole('ADMIN','TEACHER')")
    public Result<List<ExamScoreRowVO>> listByExam(
            @RequestParam Long examId,
            @RequestParam(required = false) String className) {
        return Result.ok(scoreService.listByExam(examId, className));
    }

    @GetMapping("/session")
    @PreAuthorize("hasAnyRole('ADMIN','TEACHER')")
    public Result<SessionScoreVO> sessionScores(
            @RequestParam Long sessionId,
            @RequestParam(required = false) String className) {
        return Result.ok(scoreService.sessionScores(sessionId, className));
    }

    @PostMapping("/batch")
    @PreAuthorize("hasAnyRole('ADMIN','TEACHER')")
    public Result<Integer> saveBatch(@Valid @RequestBody ScoreBatchRequest request) {
        return Result.ok(scoreService.saveBatch(request));
    }

    @DeleteMapping("/{id}")
    @PreAuthorize("hasAnyRole('ADMIN','TEACHER')")
    public Result<Void> delete(@PathVariable Long id) {
        scoreService.delete(id);
        return Result.ok();
    }

    @DeleteMapping("/session/{sessionId}/student/{studentId}")
    @PreAuthorize("hasAnyRole('ADMIN','TEACHER')")
    public Result<ScoreDeleteResultVO> deleteStudentSessionScores(
            @PathVariable Long sessionId,
            @PathVariable Long studentId) {
        return Result.ok(scoreService.deleteStudentSessionScores(sessionId, studentId));
    }

    @GetMapping("/my")
    @PreAuthorize("hasRole('STUDENT')")
    public Result<List<MyCourseVO>> myCourses() {
        return Result.ok(scoreService.myCourses());
    }

    @GetMapping("/my/sessions")
    @PreAuthorize("hasRole('STUDENT')")
    public Result<List<MyExamResultVO>> mySessions() {
        return Result.ok(scoreService.mySessions());
    }

    @GetMapping("/my/comparison")
    @PreAuthorize("hasRole('STUDENT')")
    public Result<MyComparisonVO> myComparison(
            @RequestParam Long baseSessionId,
            @RequestParam Long targetSessionId) {
        return Result.ok(scoreService.myComparison(baseSessionId, targetSessionId));
    }

    @PostMapping("/my/advice")
    @PreAuthorize("hasRole('STUDENT')")
    public Result<StudyAdviceVO> myAdvice(@Valid @RequestBody AdviceRequest request) {
        return Result.ok(scoreService.myAdvice(request.getBaseSessionId(), request.getTargetSessionId()));
    }
}
