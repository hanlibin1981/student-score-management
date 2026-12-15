package com.score.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;

@Data
@TableName("exam_result")
public class ExamResult {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long studentId;
    private Long sessionId;
    private BigDecimal totalScore;
    private Integer classRank;
    private Integer gradeRank;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}
