package com.personalassistant.communication.api;

import com.personalassistant.communication.domain.Conversation;
import com.personalassistant.communication.domain.Message;
import com.personalassistant.communication.domain.PageResult;
import com.personalassistant.communication.security.CurrentApplicationUser;
import com.personalassistant.communication.service.ConversationApplicationService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.net.URI;
import java.util.UUID;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@Validated
@RequestMapping("/api/v1/conversations")
public class ConversationController {
    private final ConversationApplicationService conversations;
    private final CurrentApplicationUser currentUser;

    public ConversationController(ConversationApplicationService conversations, CurrentApplicationUser currentUser) {
        this.conversations = conversations;
        this.currentUser = currentUser;
    }

    @PostMapping
    public ResponseEntity<Conversation> create(@AuthenticationPrincipal Jwt authentication,
                                               @Valid @RequestBody ConversationRequests.CreateConversation request) {
        Conversation created = conversations.create(currentUser.requireActive(authentication), request.title());
        return ResponseEntity.created(URI.create("/api/v1/conversations/" + created.conversationId())).body(created);
    }

    @GetMapping
    public PageResult<Conversation> list(@AuthenticationPrincipal Jwt authentication,
                                         @RequestParam(name = "page", defaultValue = "0") @Min(0) @Max(100000) int page,
                                         @RequestParam(name = "size", defaultValue = "20") @Min(1) @Max(100) int size) {
        return conversations.list(currentUser.requireActive(authentication), page, size);
    }

    @GetMapping("/{conversationId}")
    public Conversation get(@AuthenticationPrincipal Jwt authentication,
                            @PathVariable("conversationId") UUID conversationId) {
        return conversations.get(currentUser.requireActive(authentication), conversationId);
    }

    @PatchMapping("/{conversationId}")
    public Conversation rename(@AuthenticationPrincipal Jwt authentication,
                               @PathVariable("conversationId") UUID conversationId,
                               @Valid @RequestBody ConversationRequests.RenameConversation request) {
        return conversations.rename(currentUser.requireActive(authentication), conversationId, request.title());
    }

    @DeleteMapping("/{conversationId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@AuthenticationPrincipal Jwt authentication,
                       @PathVariable("conversationId") UUID conversationId) {
        conversations.delete(currentUser.requireActive(authentication), conversationId);
    }

    @PostMapping("/{conversationId}/messages")
    public ResponseEntity<Message> sendMessage(@AuthenticationPrincipal Jwt authentication,
                                               @PathVariable("conversationId") UUID conversationId,
                                               @Valid @RequestBody ConversationRequests.CreateMessage request) {
        Message created = conversations.sendMessage(currentUser.requireActive(authentication), conversationId,
                request.content());
        return ResponseEntity.status(HttpStatus.CREATED)
                .header(HttpHeaders.LOCATION, "/api/v1/conversations/" + conversationId + "/messages/" + created.messageId())
                .body(created);
    }

    @GetMapping("/{conversationId}/messages")
    public PageResult<Message> messages(@AuthenticationPrincipal Jwt authentication,
                                        @PathVariable("conversationId") UUID conversationId,
                                        @RequestParam(name = "page", defaultValue = "0") @Min(0) @Max(100000) int page,
                                        @RequestParam(name = "size", defaultValue = "50") @Min(1) @Max(100) int size) {
        return conversations.messages(currentUser.requireActive(authentication), conversationId, page, size);
    }
}
