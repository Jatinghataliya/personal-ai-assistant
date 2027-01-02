import { render, screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { ConversationWorkspace } from "./ConversationWorkspace";
import {
    createConversation,
    generateMessage,
    deleteConversation,
    listConversations,
    listMessages,
    renameConversation,
} from "../services/conversationApi";
import type { Conversation, Message, PageResult } from "../services/conversationApi";
import { ApiError } from "../services/apiClient";

vi.mock("../services/conversationApi", () => ({
    createConversation: vi.fn(),
    generateMessage: vi.fn(),
    deleteConversation: vi.fn(),
    listConversations: vi.fn(),
    listMessages: vi.fn(),
    renameConversation: vi.fn(),
}));

const first: Conversation = {
    conversationId: "conversation-1",
    title: "Java design",
    status: "ACTIVE",
    createdAt: "2027-01-01T00:00:00Z",
    updatedAt: "2027-01-01T00:00:00Z",
    messageCount: 1,
};
const userMessage: Message = {
    messageId: "message-1",
    conversationId: first.conversationId,
    sequenceNumber: 1,
    role: "USER",
    content: "Explain virtual threads",
    createdAt: "2027-01-01T00:00:00Z",
};
const page = <T,>(data: T[]): PageResult<T> => ({
    data,
    page: { number: 0, size: 100, totalElements: data.length, totalPages: data.length ? 1 : 0 },
});

describe("ConversationWorkspace", () => {
    const token = vi.fn(async () => "memory-token");
    const authExpired = vi.fn();

    beforeEach(() => {
        vi.mocked(listConversations).mockResolvedValue(page([first]));
        vi.mocked(listMessages).mockResolvedValue(page([userMessage]));
        vi.mocked(createConversation).mockResolvedValue({ ...first, conversationId: "conversation-2", title: "New conversation", messageCount: 0 });
        vi.mocked(generateMessage).mockResolvedValue({
            conversationId: "conversation-2",
            userMessage: { ...userMessage, messageId: "message-2", sequenceNumber: 2, content: "One more" },
            assistantMessage: { ...userMessage, messageId: "message-3", sequenceNumber: 3, role: "ASSISTANT", content: "Here is the explanation." },
            model: "local-model",
            usage: null,
        });
        vi.mocked(renameConversation).mockResolvedValue({ ...first, title: "Renamed Java" });
        vi.mocked(deleteConversation).mockResolvedValue(undefined);
    });

    afterEach(() => vi.clearAllMocks());

    it("loads the conversation list and chronological message history", async () => {
        vi.mocked(listMessages).mockResolvedValue(page([]));
        render(<ConversationWorkspace getAccessToken={token} onAuthenticationExpired={authExpired} />);

        expect(await screen.findByRole("heading", { name: "Java design" })).toBeInTheDocument();
        expect(screen.getByText(/assistant replies are saved to your private workspace/)).toBeInTheDocument();
        expect(screen.queryByText("Hello, how can I help?")).not.toBeInTheDocument();
    });

    it("creates a conversation and shows the persisted user and generated assistant messages", async () => {
        const user = userEvent.setup();
        render(<ConversationWorkspace getAccessToken={token} onAuthenticationExpired={authExpired} />);
        await screen.findByRole("heading", { name: "Java design" });

        await user.click(screen.getByRole("button", { name: "Create conversation" }));
        expect(createConversation).toHaveBeenCalledWith("New conversation", token);
        await user.type(screen.getByRole("textbox", { name: "Message" }), "One more");
        await user.click(screen.getByRole("button", { name: "Send message" }));

        expect(generateMessage).toHaveBeenCalledWith("conversation-2", "One more", expect.any(String), token);
        expect(await screen.findByText("One more")).toBeInTheDocument();
        expect(await screen.findByText("Here is the explanation.")).toBeInTheDocument();
    });

    it("renames a conversation and asks before deleting it", async () => {
        const user = userEvent.setup();
        const confirm = vi.fn(() => true);
        vi.stubGlobal("confirm", confirm);
        render(<ConversationWorkspace getAccessToken={token} onAuthenticationExpired={authExpired} />);
        await screen.findByRole("heading", { name: "Java design" });

        await user.click(screen.getByRole("button", { name: "Rename Java design" }));
        const renameInput = screen.getByRole("textbox", { name: "Rename conversation" });
        await user.clear(renameInput);
        await user.type(renameInput, "Renamed Java");
        await user.click(screen.getByRole("button", { name: "Save conversation title" }));
        expect(await screen.findByRole("heading", { name: "Renamed Java" })).toBeInTheDocument();

        await user.click(screen.getByRole("button", { name: "Delete Renamed Java" }));
        expect(confirm).toHaveBeenCalledWith("Delete “Renamed Java” and its messages?");
        expect(deleteConversation).toHaveBeenCalledWith("conversation-1", token);
    });

    it("restarts authentication after an expired API session", async () => {
        vi.mocked(listConversations).mockRejectedValueOnce(
            new ApiError("Sign in again", 401, "AUTHENTICATION_REQUIRED"),
        );
        render(<ConversationWorkspace getAccessToken={token} onAuthenticationExpired={authExpired} />);

        await waitFor(() => expect(authExpired).toHaveBeenCalledOnce());
    });
});
