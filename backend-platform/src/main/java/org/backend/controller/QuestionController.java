package org.backend.controller;
import org.backend.dto.QuestionDto;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.bind.annotation.RequestMapping;
import org.backend.service.QuestionService;

import java.util.List;

@RestController
@RequestMapping("api/questions")
public class QuestionController {
    private final QuestionService questionService;

    public QuestionController(QuestionService questionService) {
        this.questionService = questionService;
    }

    @GetMapping
    public List<QuestionDto>  getAllQuestions(){
        return questionService.getAllQuestions()
                .stream()
                .map(QuestionDto::fromEntity)
                .toList();
    }



}
