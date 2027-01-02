package com.personalassistant.llmgateway.service;

import com.personalassistant.llmgateway.api.ChatCompletionRequest;
import com.personalassistant.llmgateway.api.ChatCompletionResponse;
import com.personalassistant.llmgateway.api.LlmApiException;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Semaphore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.prompt.ChatOptions;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.tokenizer.JTokkitTokenCountEstimator;
import org.springframework.ai.tokenizer.TokenCountEstimator;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

@Service
public class ChatGenerationService {
    private static final Logger log = LoggerFactory.getLogger(ChatGenerationService.class);
    private final ChatModel model;
    private final TokenCountEstimator tokenEstimator = new JTokkitTokenCountEstimator();
    private final MeterRegistry metrics;
    private final Semaphore capacity;
    private final int contextBudget;
    private final int maxOutputTokens;
    private final String provider;

    public ChatGenerationService(ChatModel model, MeterRegistry metrics,
                                 @org.springframework.beans.factory.annotation.Value("${llm.max-concurrent-requests:3}") int maxConcurrent,
                                 @org.springframework.beans.factory.annotation.Value("${llm.context-token-budget:8000}") int contextBudget,
                                 @org.springframework.beans.factory.annotation.Value("${llm.max-output-tokens:1000}") int maxOutputTokens,
                                 @org.springframework.beans.factory.annotation.Value("${llm.provider:ollama}") String provider) {
        if (maxConcurrent < 1 || contextBudget < 1 || maxOutputTokens < 1) {
            throw new IllegalArgumentException("LLM limits must be positive");
        }
        this.model = model;
        this.metrics = metrics;
        this.capacity = new Semaphore(maxConcurrent, true);
        this.contextBudget = contextBudget;
        this.maxOutputTokens = maxOutputTokens;
        this.provider = provider;
    }

    public ChatCompletionResponse complete(ChatCompletionRequest request) {
        if (!capacity.tryAcquire()) {
            metrics.counter("llm.requests.rejected", "reason", "capacity").increment();
            throw new LlmApiException(HttpStatus.TOO_MANY_REQUESTS, "LLM_CAPACITY_EXCEEDED",
                    "The model is busy; retry the request shortly");
        }
        long started = System.nanoTime();
        metrics.counter("llm.requests", "provider", provider).increment();
        try {
            List<Message> messages = boundedMessages(request);
            int requestedOutputLimit = request.maxTokens() == null ? maxOutputTokens : Math.min(maxOutputTokens, request.maxTokens());
            ChatOptions options = ChatOptions.builder().maxTokens(requestedOutputLimit).build();
            ChatResponse response = model.call(new Prompt(messages, options));
            String content = response == null || response.getResult() == null
                    || response.getResult().getOutput() == null
                    ? null : response.getResult().getOutput().getText();
            if (content == null || content.isBlank()) {
                throw new LlmApiException(HttpStatus.BAD_GATEWAY, "LLM_INVALID_RESPONSE",
                        "The model did not return a usable response");
            }
            var usage = response.getMetadata() == null ? null : response.getMetadata().getUsage();
            String modelName = response.getMetadata() == null ? null : response.getMetadata().getModel();
            metrics.counter("llm.responses", "provider", provider, "outcome", "success").increment();
            return new ChatCompletionResponse(content, modelName,
                    usage == null ? null : usage.getPromptTokens(),
                    usage == null ? null : usage.getCompletionTokens(),
                    usage == null ? null : usage.getTotalTokens(), messages.size() - 1);
        } catch (LlmApiException exception) {
            metrics.counter("llm.responses", "provider", provider, "outcome", "rejected").increment();
            throw exception;
        } catch (RuntimeException exception) {
            // Provider exception messages may include prompt text or credentials; never log them.
            log.warn("LLM provider invocation failed");
            metrics.counter("llm.responses", "provider", provider, "outcome", "provider_error").increment();
            throw new LlmApiException(HttpStatus.SERVICE_UNAVAILABLE, "LLM_PROVIDER_UNAVAILABLE",
                    "The configured model provider is temporarily unavailable");
        } finally {
            metrics.timer("llm.provider.latency", "provider", provider).record(System.nanoTime() - started,
                    java.util.concurrent.TimeUnit.NANOSECONDS);
            capacity.release();
        }
    }

    private List<Message> boundedMessages(ChatCompletionRequest request) {
        List<Message> messages = new ArrayList<>();
        messages.add(new SystemMessage(request.systemInstruction()));
        for (ChatCompletionRequest.ChatMessage item : request.messages()) {
            switch (item.role()) {
                case "USER" -> messages.add(new UserMessage(item.content()));
                case "ASSISTANT" -> messages.add(new AssistantMessage(item.content()));
                default -> throw new LlmApiException(HttpStatus.BAD_REQUEST, "INVALID_MODEL_REQUEST",
                        "Only user and assistant history messages are supported");
            }
        }
        if (!(messages.get(messages.size() - 1) instanceof UserMessage)) {
            throw new LlmApiException(HttpStatus.BAD_REQUEST, "INVALID_MODEL_REQUEST",
                    "The most recent message must be from the user");
        }
        while (estimatedTokens(messages) > contextBudget && messages.size() > 2) {
            messages.remove(1);
        }
        if (estimatedTokens(messages) > contextBudget) {
            throw new LlmApiException(HttpStatus.PAYLOAD_TOO_LARGE, "LLM_CONTEXT_TOO_LARGE",
                    "The current message and system instruction exceed the context budget");
        }
        return List.copyOf(messages);
    }

    private int estimatedTokens(List<Message> messages) {
        return messages.stream().mapToInt(message -> tokenEstimator.estimate(message.getText())).sum();
    }
}
