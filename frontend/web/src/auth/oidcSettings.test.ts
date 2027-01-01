import { describe, expect, it } from "vitest";
import { createOidcSettings, refreshTokenRenewalArgs } from "./oidcSettings";

const env = {
    VITE_OIDC_AUTHORITY:
        "http://localhost:8180/realms/personal-assistant-local",
    VITE_OIDC_CLIENT_ID: "personal-assistant-web",
    VITE_OIDC_REDIRECT_URI: "http://localhost:5173/auth/callback",
    VITE_OIDC_POST_LOGOUT_REDIRECT_URI: "http://localhost:5173/",
};

describe("OIDC browser storage policy", () => {
    it("explicitly opts out of iframe authentication for silent renewal", () => {
        expect(refreshTokenRenewalArgs).toEqual({ forceIframeAuth: false });
    });

    it("uses Authorization Code with PKCE and keeps user tokens in an explicitly in-memory store", async () => {
        const settings = createOidcSettings(env);
        expect(settings.response_type).toBe("code");
        expect(settings.automaticSilentRenew).toBe(false);
        expect(settings).not.toHaveProperty("silent_redirect_uri");
        expect(settings.authority).toBe(env.VITE_OIDC_AUTHORITY);
        expect(settings.client_id).toBe("personal-assistant-web");
        await settings.userStore.set(
            "user",
            JSON.stringify({
                access_token: "access-sentinel",
                refresh_token: "refresh-sentinel",
            }),
        );

        expect(await settings.userStore.get("user")).toContain(
            "access-sentinel",
        );
        expect(localStorage.length).toBe(0);
        expect(sessionStorage.length).toBe(0);
        const afterReload = createOidcSettings(env);
        expect(await afterReload.userStore.get("user")).toBeUndefined();
    });

    it("keeps temporary state and the PKCE verifier in a separate session state store across redirect reload", async () => {
        const settings = createOidcSettings(env);
        const transaction = JSON.stringify({
            state: "state-sentinel",
            code_verifier: "temporary-pkce-verifier",
            redirect_uri: env.VITE_OIDC_REDIRECT_URI,
        });
        await settings.stateStore.set("state-sentinel", transaction);

        const callbackSettings = createOidcSettings(env);
        const restored =
            await callbackSettings.stateStore.get("state-sentinel");
        expect(restored).toContain("temporary-pkce-verifier");
        expect(localStorage.length).toBe(0);
        expect(
            [...Array(sessionStorage.length).keys()]
                .map((index) => sessionStorage.key(index) ?? "")
                .join(" "),
        ).toContain("personal-assistant.oidc-state.");
        expect(
            sessionStorage.getItem(
                "personal-assistant.oidc-state.state-sentinel",
            ),
        ).not.toMatch(/access_token|refresh_token/);
    });
});
