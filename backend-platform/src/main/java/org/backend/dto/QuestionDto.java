package org.backend.dto;

import lombok.Data;
import org.backend.model.Question;

import java.util.List;
import java.util.UUID;

@Data
public class QuestionDto {
    private UUID id;
    private String text;

    /** surveys.questions.default_type_code (text, single_choice, scale, ...). */
    private String type;

    private String category;

    private List<String> tags;

    public static QuestionDto fromEntity(Question question) {
        QuestionDto questionDto = new QuestionDto();
        questionDto.setId(question.getId());
        questionDto.setText(question.getText());
        questionDto.setType(question.getDefaultTypeCode());
        questionDto.setCategory(question.getCategory());
        questionDto.setTags(question.getTags());
        return questionDto;
    }
}
