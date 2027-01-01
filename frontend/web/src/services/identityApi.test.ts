import { afterEach, describe, expect, it, vi } from "vitest";
import {
    ApiError,
    getCurrentAuthorization,
    getCurrentProfile,
} from "./identityApi";

function response(status: number, body: unknown) {
    return {
        ok: status >= 200 && status < 300,
        status,
        json: vi.fn(async () => body),
    } as unknown as Response;
}

describe("Identity API client", () => {
    afterEach(() => vi.unstubAllGlobals());

    it("sends the Keycloak access token only as a bearer header and omits cookies", async () => {
        vi.stubEnv("VITE_API_BASE_URL", "http://localhost:8080");
        const fetchMock = vi.fn(async () =>
            response(200, {
                userId: "6cb44b7b-f8e6-47c2-844b-aa2f6b6ecf2c",
                email: "owner@example.test",
                displayName: "Workspace Owner",
                status: "ACTIVE",
                createdAt: "2027-01-01T00:00:00Z",
                updatedAt: "2027-01-01T00:00:00Z",
            }),
        );
        vi.stubGlobal("fetch", fetchMock);

        const profile = await getCurrentProfile("access-token-sentinel");
        const [url, init] = fetchMock.mock.calls[0] as unknown as [
            string,
            RequestInit,
        ];
        expect(url).toBe("http://localhost:8080/api/v1/identity/me");
        expect(new Headers(init.headers).get("Authorization")).toBe(
            "Bearer access-token-sentinel",
        );
        expect(init.credentials).toBe("omit");
        expect(profile.displayName).toBe("Workspace Owner");
    });

    it("preserves the Identity Service problem code instead of treating every 403 alike", async () => {
        vi.stubEnv("VITE_API_BASE_URL", "http://localhost:8080");
        vi.stubGlobal(
            "fetch",
            vi.fn(async () =>
                response(403, {
                    title: "Identity request rejected",
                    detail: "An operator must provision this Keycloak identity before application access",
                    code: "IDENTITY_NOT_PROVISIONED",
                }),
            ),
        );

        await expect(
            getCurrentAuthorization("access-token-sentinel"),
        ).rejects.toMatchObject({
            status: 403,
            code: "IDENTITY_NOT_PROVISIONED",
        } satisfies Partial<ApiError>);
    });
});
