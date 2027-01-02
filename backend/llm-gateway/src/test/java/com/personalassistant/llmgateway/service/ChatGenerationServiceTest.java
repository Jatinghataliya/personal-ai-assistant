package com.personalassistant.llmgateway.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.personalassistant.llmgateway.api.ChatCompletionRequest;
import com.personalassistant.llmgateway.api.LlmApiException;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.http.HttpStatus;

class ChatGenerationServiceTest {
    @Test
    void keepsSystemInstructionSeparateAndCapsOutputTokens() {
        ChatModel model = mock(ChatModel.class);
        when(model.call(any(Prompt.class))).thenReturn(new ChatResponse(
                List.of(new Generation(new AssistantMessage("A clear answer")))));
        ChatGenerationService service = new ChatGenerationService(model, new SimpleMeterRegistry(), 3, 8000, 1000, "ollama");

        var result = service.complete(new ChatCompletionRequest("Be clear", List.of(
                new ChatCompletionRequest.ChatMessage("USER", "Explain virtual threads"))));

        assertEquals("A clear answer", result.content());
        org.mockito.ArgumentCaptor<Prompt> prompt = org.mockito.ArgumentCaptor.forClass(Prompt.class);
        verify(model).call(prompt.capture());
        assertEquals("Be clear", prompt.getValue().getSystemMessage().getText());
        assertEquals("Explain virtual threads", prompt.getValue().getUserMessage().getText());
        assertEquals(1000, prompt.getValue().getOptions().getMaxTokens());
    }

    @Test
    void dropsOldestContextUntilTheConfiguredTokenBudgetFits() {
        ChatModel model = mock(ChatModel.class);
        when(model.call(any(Prompt.class))).thenReturn(new ChatResponse(
                List.of(new Generation(new AssistantMessage("answer")))));
        ChatGenerationService service = new ChatGenerationService(model, new SimpleMeterRegistry(), 3, 35, 1000, "ollama");
        String oldText = "old context ".repeat(40);

        service.complete(new ChatCompletionRequest("System", List.of(
                new ChatCompletionRequest.ChatMessage("USER", oldText),
                new ChatCompletionRequest.ChatMessage("ASSISTANT", oldText),
                new ChatCompletionRequest.ChatMessage("USER", "current question"))));

        org.mockito.ArgumentCaptor<Prompt> prompt = org.mockito.ArgumentCaptor.forClass(Prompt.class);
        verify(model).call(prompt.capture());
        assertEquals(2, prompt.getValue().getInstructions().size());
        assertEquals("current question", prompt.getValue().getUserMessage().getText());
    }

    @Test
    void neverDropsTheCurrentUserMessageWhenItCannotFit() {
        ChatGenerationService service = new ChatGenerationService(mock(ChatModel.class), new SimpleMeterRegistry(),
                3, 2, 1000, "ollama");
        LlmApiException error = assertThrows(LlmApiException.class, () -> service.complete(
                new ChatCompletionRequest("System", List.of(new ChatCompletionRequest.ChatMessage("USER", "too large")))));
        assertEquals(HttpStatus.PAYLOAD_TOO_LARGE, error.status());
        assertEquals("LLM_CONTEXT_TOO_LARGE", error.code());
    }

    @Test
    void rejectsUnsupportedRolesWithoutCallingProvider() {
        ChatModel model = mock(ChatModel.class);
        ChatGenerationService service = new ChatGenerationService(model, new SimpleMeterRegistry(), 3, 8000, 1000, "ollama");
        assertThrows(LlmApiException.class, () -> service.complete(new ChatCompletionRequest("System", List.of(
                new ChatCompletionRequest.ChatMessage("SYSTEM", "not allowed")))));
        org.mockito.Mockito.verifyNoInteractions(model);
    }
}
