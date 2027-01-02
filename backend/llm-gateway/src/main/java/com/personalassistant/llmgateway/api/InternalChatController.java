package com.personalassistant.llmgateway.api;

import com.personalassistant.llmgateway.service.ChatGenerationService;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/internal/v1/chat")
public class InternalChatController {
    private final ChatGenerationService generation;

    public InternalChatController(ChatGenerationService generation) {
        this.generation = generation;
    }

    @PostMapping("/completions")
    public ChatCompletionResponse complete(@Valid @RequestBody ChatCompletionRequest request) {
        return generation.complete(request);
    }
}
