package com.personalassistant.communication.api;

import com.personalassistant.communication.domain.Conversation;
import com.personalassistant.communication.domain.Message;
import com.personalassistant.communication.domain.PageResult;
import com.personalassistant.communication.domain.TurnReservation;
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
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@Validated
@RequestMapping("/api/v1/conversations")
public class ConversationController {
    private final ConversationApplicationService conversations;
    private final CurrentApplicationUser currentUser;
    private final ObjectProvider<JwtDecoder> jwtDecoders;

    public ConversationController(ConversationApplicationService conversations, CurrentApplicationUser currentUser,
                                  ObjectProvider<JwtDecoder> jwtDecoders) {
        this.conversations = conversations;
        this.currentUser = currentUser;
        this.jwtDecoders = jwtDecoders;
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

    @PostMapping("/{conversationId}/turns")
    public TurnReservation reserveTurn(@RequestHeader("X-User-Authorization") String userAuthorization,
                                       @PathVariable("conversationId") UUID conversationId,
                                       @RequestHeader("Idempotency-Key") UUID idempotencyKey,
                                       @Valid @RequestBody TurnRequests.BeginTurn request) {
        return conversations.reserveTurn(userId(userAuthorization), conversationId,
                idempotencyKey, request.content());
    }

    @GetMapping("/{conversationId}/context")
    public java.util.List<Message> context(@RequestHeader("X-User-Authorization") String userAuthorization,
                                           @PathVariable("conversationId") UUID conversationId,
                                           @RequestParam(name = "limit", defaultValue = "20") @Min(1) @Max(100) int limit) {
        return conversations.recentContext(userId(userAuthorization), conversationId, limit);
    }

    @GetMapping("/{conversationId}/messages")
    public PageResult<Message> messages(@AuthenticationPrincipal Jwt authentication,
                                        @PathVariable("conversationId") UUID conversationId,
                                        @RequestParam(name = "page", defaultValue = "0") @Min(0) @Max(100000) int page,
                                        @RequestParam(name = "size", defaultValue = "50") @Min(1) @Max(100) int size) {
        return conversations.messages(currentUser.requireActive(authentication), conversationId, page, size);
    }

    private UUID userId(String authorization) {
        if (authorization == null || !authorization.startsWith("Bearer ") || authorization.length() <= 7) {
            throw new CommunicationException(HttpStatus.UNAUTHORIZED, "AUTHENTICATION_REQUIRED", "A valid user bearer token is required");
        }
        try {
            JwtDecoder jwtDecoder = jwtDecoders.getIfAvailable();
            if (jwtDecoder == null) throw new CommunicationException(HttpStatus.SERVICE_UNAVAILABLE,
                    "IDENTITY_VALIDATION_UNAVAILABLE", "User identity validation is unavailable");
            return currentUser.requireActive(jwtDecoder.decode(authorization.substring(7)));
        } catch (JwtException exception) {
            throw new CommunicationException(HttpStatus.UNAUTHORIZED, "AUTHENTICATION_REQUIRED", "A valid user bearer token is required");
        }
    }
}
