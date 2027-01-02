import { afterEach, describe, expect, it, vi } from "vitest";
import { createMessage, generateMessage, listConversations } from "./conversationApi";

function response(body: unknown, status = 200) {
    return {
        ok: status >= 200 && status < 300,
        status,
        json: vi.fn(async () => body),
    } as unknown as Response;
}

describe("conversation API client", () => {
    afterEach(() => vi.unstubAllGlobals());

    it("uses the current in-memory access token for conversation requests", async () => {
        vi.stubEnv("VITE_API_BASE_URL", "http://localhost:8080");
        const fetchMock = vi.fn(async () =>
            response({ data: [], page: { number: 0, size: 100, totalElements: 0, totalPages: 0 } }),
        );
        vi.stubGlobal("fetch", fetchMock);

        await listConversations(async () => "memory-only-token");

        const [url, init] = fetchMock.mock.calls[0] as unknown as [string, RequestInit];
        expect(url).toBe("http://localhost:8080/api/v1/conversations?page=0&size=100");
        expect(new Headers(init.headers).get("Authorization")).toBe("Bearer memory-only-token");
        expect(init.credentials).toBe("omit");
        expect(localStorage.length).toBe(0);
        expect(sessionStorage.length).toBe(0);
    });

    it("persists the submitted text without inventing an assistant response", async () => {
        vi.stubEnv("VITE_API_BASE_URL", "http://localhost:8080");
        vi.stubGlobal("fetch", vi.fn(async () => response({
            messageId: "message-1",
            conversationId: "conversation-1",
            sequenceNumber: 1,
            role: "USER",
            content: "Hello",
            createdAt: "2027-01-01T00:00:00Z",
        }, 201)));

        const result = await createMessage("conversation-1", "Hello", async () => "token");

        expect(result.role).toBe("USER");
        expect(result.content).toBe("Hello");
    });

    it("does not call the API when the session cannot supply a token", async () => {
        vi.stubEnv("VITE_API_BASE_URL", "http://localhost:8080");
        const fetchMock = vi.fn();
        vi.stubGlobal("fetch", fetchMock);

        await expect(listConversations(async () => { throw new Error("expired"); }))
            .rejects.toMatchObject({ status: 401, code: "AUTHENTICATION_REQUIRED" });
        expect(fetchMock).not.toHaveBeenCalled();
    });

    it("sends AI turns with a stable idempotency header and bounded long request timeout", async () => {
        vi.stubEnv("VITE_API_BASE_URL", "http://localhost:8080");
        const fetchMock = vi.fn(async () => response({}));
        vi.stubGlobal("fetch", fetchMock);

        await generateMessage("conversation-1", "Hello", "idempotency-key", async () => "token");

        const [, init] = fetchMock.mock.calls[0] as unknown as [string, RequestInit];
        expect(new Headers(init.headers).get("Authorization")).toBe("Bearer token");
        expect(new Headers(init.headers).get("Idempotency-Key")).toBe("idempotency-key");
        expect(init.signal).toBeDefined();
    });
});
