import { render, screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { User } from "oidc-client-ts";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { App } from "./App";
import type { OidcManagerPort } from "../auth/OidcSession";

function makeUser(userState: unknown = undefined) {
    return new User({
        access_token: "in-memory-access-sentinel",
        refresh_token: "in-memory-refresh-sentinel",
        token_type: "Bearer",
        expires_at: Math.floor(Date.now() / 1_000) + 300,
        profile: {
            sub: "local-owner-subject",
            iss: "http://localhost:8180/realms/personal-assistant-local",
            aud: "personal-assistant-web",
            exp: Math.floor(Date.now() / 1_000) + 300,
            iat: Math.floor(Date.now() / 1_000),
        },
        userState,
    });
}

function fakeManager(
    initialUser: User | null = null,
    callbackUser = makeUser({ returnTo: "/settings" }),
) {
    let currentUser = initialUser;
    const manager: OidcManagerPort = {
        getUser: vi.fn(async () => currentUser),
        signinRedirect: vi.fn(async () => undefined),
        signinRedirectCallback: vi.fn(async () => {
            currentUser = callbackUser;
            return callbackUser;
        }),
        signinSilent: vi.fn(async () => currentUser),
        signoutRedirect: vi.fn(async () => undefined),
        removeUser: vi.fn(async () => {
            currentUser = null;
        }),
    };
    return manager;
}

function apiResponse(body: unknown) {
    return { ok: true, status: 200, json: async () => body } as Response;
}

describe("application authentication entry points", () => {
    afterEach(() => vi.unstubAllGlobals());

    beforeEach(() => {
        window.history.replaceState({}, "", "/");
        vi.stubEnv("VITE_API_BASE_URL", "http://localhost:8080");
    });

    it("automatically starts a top-level Keycloak redirect for an unauthenticated visitor", async () => {
        const manager = fakeManager(null);
        const fetchMock = vi.fn();
        vi.stubGlobal("fetch", fetchMock);
        render(<App manager={manager} />);

        expect(
            await screen.findByText("Connecting to Keycloak…"),
        ).toBeInTheDocument();
        await waitFor(() =>
            expect(manager.signinRedirect).toHaveBeenCalledWith({
                state: { returnTo: "/" },
            }),
        );
        expect(fetchMock).not.toHaveBeenCalled();
    });

    it("handles the registered OIDC callback, restores the requested route and loads Identity-owned role data", async () => {
        window.history.replaceState(
            {},
            "",
            "/auth/callback?code=fake-code&state=fake-state",
        );
        const manager = fakeManager(null, makeUser({ returnTo: "/settings" }));
        const fetchMock = vi
            .fn()
            .mockResolvedValueOnce(
                apiResponse({
                    userId: "owner-id",
                    status: "ACTIVE",
                    roles: ["USER", "OWNER"],
                    updatedAt: null,
                }),
            )
            .mockResolvedValueOnce(
                apiResponse({
                    userId: "owner-id",
                    email: "owner@example.test",
                    displayName: "Workspace Owner",
                    status: "ACTIVE",
                    createdAt: "2027-01-01T00:00:00Z",
                    updatedAt: "2027-01-01T00:00:00Z",
                }),
            );
        vi.stubGlobal("fetch", fetchMock);

        render(<App manager={manager} />);

        expect(
            await screen.findByRole("heading", { name: "Account" }),
        ).toBeInTheDocument();
        expect(
            (await screen.findAllByText("Workspace Owner")).length,
        ).toBeGreaterThan(0);
        expect(screen.getAllByText("OWNER").length).toBeGreaterThan(0);
        expect(manager.signinRedirectCallback).toHaveBeenCalledOnce();
        expect(localStorage.length).toBe(0);
        expect(sessionStorage.length).toBe(0);
        await waitFor(() => expect(fetchMock).toHaveBeenCalledTimes(2));
        const authorizationHeaders = fetchMock.mock.calls.map((call) => {
            const [, init] = call as unknown as [string, RequestInit];
            return new Headers(init.headers).get("Authorization");
        });
        expect(authorizationHeaders).toEqual([
            "Bearer in-memory-access-sentinel",
            "Bearer in-memory-access-sentinel",
        ]);
    });

    it("shows an OIDC callback error without accepting application identity data", async () => {
        window.history.replaceState(
            {},
            "",
            "/auth/callback?error=access_denied&error_description=denied",
        );
        const manager = fakeManager(null);
        render(<App manager={manager} />);

        expect(await screen.findByRole("alert")).toHaveTextContent(
            "Keycloak could not complete sign-in",
        );
        expect(manager.signinRedirectCallback).not.toHaveBeenCalled();
    });

    it("shows a callback validation error from the OIDC client and allows a new sign-in", async () => {
        window.history.replaceState(
            {},
            "",
            "/auth/callback?code=fake-code&state=fake-state",
        );
        const manager = fakeManager(null);
        manager.signinRedirectCallback = vi.fn(async () => {
            throw new Error("OIDC state or issuer validation failed.");
        });
        render(<App manager={manager} />);

        expect(await screen.findByRole("alert")).toHaveTextContent(
            "OIDC state or issuer validation failed",
        );
        await userEvent.click(
            screen.getByRole("button", {
                name: /continue with secure sign-in/i,
            }),
        );
        expect(manager.signinRedirect).toHaveBeenCalledWith({
            state: { returnTo: "/" },
        });
    });
});
