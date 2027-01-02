import type { AccessTokenProvider } from "./apiClient";
import { apiRequest } from "./apiClient";

export interface Conversation {
    conversationId: string;
    title: string;
    status: "ACTIVE" | "ARCHIVED" | "DELETED";
    createdAt: string;
    updatedAt: string;
    messageCount: number;
}

export interface Message {
    messageId: string;
    conversationId: string;
    sequenceNumber: number;
    role: "USER" | "ASSISTANT" | "SYSTEM";
    content: string;
    createdAt: string;
}

export interface PageResult<T> {
    data: T[];
    page: {
        number: number;
        size: number;
        totalElements: number;
        totalPages: number;
    };
}

export function listConversations(
    getAccessToken: AccessTokenProvider,
    page = 0,
    size = 100,
): Promise<PageResult<Conversation>> {
    return apiRequest(
        `/api/v1/conversations?page=${page}&size=${size}`,
        "GET",
        getAccessToken,
    );
}

export function createConversation(
    title: string,
    getAccessToken: AccessTokenProvider,
): Promise<Conversation> {
    return apiRequest(
        "/api/v1/conversations",
        "POST",
        getAccessToken,
        { title },
    );
}

export function getConversation(
    conversationId: string,
    getAccessToken: AccessTokenProvider,
): Promise<Conversation> {
    return apiRequest(
        `/api/v1/conversations/${encodeURIComponent(conversationId)}`,
        "GET",
        getAccessToken,
    );
}

export function renameConversation(
    conversationId: string,
    title: string,
    getAccessToken: AccessTokenProvider,
): Promise<Conversation> {
    return apiRequest(
        `/api/v1/conversations/${encodeURIComponent(conversationId)}`,
        "PATCH",
        getAccessToken,
        { title },
    );
}

export function deleteConversation(
    conversationId: string,
    getAccessToken: AccessTokenProvider,
): Promise<void> {
    return apiRequest(
        `/api/v1/conversations/${encodeURIComponent(conversationId)}`,
        "DELETE",
        getAccessToken,
    );
}

export function listMessages(
    conversationId: string,
    getAccessToken: AccessTokenProvider,
    page = 0,
    size = 100,
): Promise<PageResult<Message>> {
    return apiRequest(
        `/api/v1/conversations/${encodeURIComponent(conversationId)}/messages?page=${page}&size=${size}`,
        "GET",
        getAccessToken,
    );
}

export function createMessage(
    conversationId: string,
    content: string,
    getAccessToken: AccessTokenProvider,
): Promise<Message> {
    return apiRequest(
        `/api/v1/conversations/${encodeURIComponent(conversationId)}/messages`,
        "POST",
        getAccessToken,
        { content },
    );
}

export interface GeneratedTurn {
    conversationId: string;
    userMessage: Message;
    assistantMessage: Message;
    model: string | null;
    usage: { promptTokens: number | null; completionTokens: number | null; totalTokens: number | null } | null;
}

export function generateMessage(
    conversationId: string,
    content: string,
    idempotencyKey: string,
    getAccessToken: AccessTokenProvider,
): Promise<GeneratedTurn> {
    return apiRequest(
        `/api/v1/ai/conversations/${encodeURIComponent(conversationId)}/messages`,
        "POST",
        getAccessToken,
        { content },
        95_000,
        { "Idempotency-Key": idempotencyKey },
    );
}
