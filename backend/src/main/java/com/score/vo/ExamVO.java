package com.score.vo;

import com.score.entity.Exam;
import com.score.entity.ExamSession;

import java.time.LocalDate;

public record ExamVO(Long id, Long sessionId, Long courseId, String name,
                     LocalDate examDate, Integer fullScore) {

    public static ExamVO from(Exam exam, ExamSession session) {
        return new ExamVO(exam.getId(), exam.getSessionId(), exam.getCourseId(),
                session.getName(), session.getExamDate(), exam.getFullScore());
    }
}
