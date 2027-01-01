import { afterEach, describe, expect, it, vi } from "vitest";
import { User, UserManager } from "oidc-client-ts";
import { createOidcSettings, refreshTokenRenewalArgs } from "./oidcSettings";

const env = {
    VITE_OIDC_AUTHORITY:
        "http://localhost:8180/realms/personal-assistant-local",
    VITE_OIDC_CLIENT_ID: "personal-assistant-web",
    VITE_OIDC_REDIRECT_URI: "http://localhost:5173/auth/callback",
    VITE_OIDC_POST_LOGOUT_REDIRECT_URI: "http://localhost:5173/",
};

describe("oidc-client-ts refresh grant selection", () => {
    afterEach(() => {
        vi.unstubAllGlobals();
    });

    it("uses the refresh-token grant and persists the rotated token without iframe navigation", async () => {
        const fetchMock = vi.fn(
            async (input: RequestInfo | URL, init?: RequestInit) => {
                expect(String(input)).toBe(
                    `${env.VITE_OIDC_AUTHORITY}/protocol/openid-connect/token`,
                );
                expect(init?.method).toBe("POST");
                return new Response(
                    JSON.stringify({
                        access_token: "renewed-access-token",
                        refresh_token: "rotated-refresh-token",
                        token_type: "Bearer",
                        expires_in: 300,
                        scope: "openid profile email",
                    }),
                    {
                        status: 200,
                        headers: { "Content-Type": "application/json" },
                    },
                );
            },
        );
        vi.stubGlobal("fetch", fetchMock);

        const manager = new UserManager({
            ...createOidcSettings(env),
            metadata: {
                issuer: env.VITE_OIDC_AUTHORITY,
                token_endpoint: `${env.VITE_OIDC_AUTHORITY}/protocol/openid-connect/token`,
            },
        });
        await manager.storeUser(
            new User({
                access_token: "expired-access-token",
                refresh_token: "initial-refresh-token",
                token_type: "Bearer",
                expires_at: Math.floor(Date.now() / 1_000) - 10,
                profile: {
                    sub: "keycloak-subject",
                    iss: env.VITE_OIDC_AUTHORITY,
                    aud: env.VITE_OIDC_CLIENT_ID,
                    exp: Math.floor(Date.now() / 1_000) - 10,
                    iat: Math.floor(Date.now() / 1_000) - 310,
                },
            }),
        );

        const renewed = await manager.signinSilent(refreshTokenRenewalArgs);

        expect(fetchMock).toHaveBeenCalledOnce();
        const [requestUrl, requestInit] = fetchMock.mock.calls[0];
        expect(requestUrl).toBe(
            `${env.VITE_OIDC_AUTHORITY}/protocol/openid-connect/token`,
        );
        const body = new URLSearchParams(String(requestInit?.body));
        expect(body.get("grant_type")).toBe("refresh_token");
        expect(body.get("refresh_token")).toBe("initial-refresh-token");
        expect(renewed?.access_token).toBe("renewed-access-token");
        expect(renewed?.refresh_token).toBe("rotated-refresh-token");
        expect((await manager.getUser())?.refresh_token).toBe(
            "rotated-refresh-token",
        );
        expect(sessionStorage.length).toBe(0);
    });
});
