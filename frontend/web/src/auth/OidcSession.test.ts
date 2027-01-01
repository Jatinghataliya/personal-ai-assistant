import { beforeEach, describe, expect, it, vi } from "vitest";
import { User } from "oidc-client-ts";
import { OidcSession, type OidcManagerPort } from "./OidcSession";

function makeUser(expiresIn: number, userState: unknown = undefined): User {
    return new User({
        access_token: `access-${expiresIn}`,
        refresh_token: "refresh-token-sentinel",
        token_type: "Bearer",
        expires_at: Math.floor(Date.now() / 1_000) + expiresIn,
        profile: {
            sub: "keycloak-subject",
            iss: "http://localhost:8180/realms/personal-assistant-local",
            aud: "personal-assistant-web",
            exp: Math.floor(Date.now() / 1_000) + expiresIn,
            iat: Math.floor(Date.now() / 1_000),
        },
        userState,
    });
}

function makeManager(overrides: Partial<OidcManagerPort> = {}) {
    let currentUser: User | null = null;
    const manager: OidcManagerPort = {
        getUser: vi.fn(async () => currentUser),
        signinRedirect: vi.fn(async () => undefined),
        signinRedirectCallback: vi.fn(async () => {
            currentUser = makeUser(300, { returnTo: "/settings" });
            return currentUser;
        }),
        signinSilent: vi.fn(async () => {
            currentUser = makeUser(300);
            return currentUser;
        }),
        signoutRedirect: vi.fn(async () => undefined),
        removeUser: vi.fn(async () => {
            currentUser = null;
        }),
        ...overrides,
    };
    return {
        manager,
        setUser: (user: User | null) => {
            currentUser = user;
        },
    };
}

describe("OIDC session coordination", () => {
    beforeEach(() => vi.clearAllMocks());

    it("starts a PKCE login redirect and returns to the route recorded by the callback", async () => {
        const { manager } = makeManager();
        const session = new OidcSession(manager, vi.fn());

        await session.startLogin("/settings");
        expect(manager.signinRedirect).toHaveBeenCalledWith({
            state: { returnTo: "/settings" },
        });

        const result = await session.completeSignIn();
        expect(manager.signinRedirectCallback).toHaveBeenCalledOnce();
        expect(result.returnTo).toBe("/settings");
        expect(result.user.profile.sub).toBe("keycloak-subject");
    });

    it("restarts top-level authorization after a full reload so Keycloak SSO can restore the session", async () => {
        const { manager } = makeManager();
        const sessionAfterReload = new OidcSession(manager, vi.fn());
        expect(await sessionAfterReload.currentUser()).toBeNull();

        await sessionAfterReload.startLogin("/settings");
        expect(manager.signinRedirect).toHaveBeenCalledWith({
            state: { returnTo: "/settings" },
        });
    });

    it("coalesces concurrent token refresh calls into one rotating refresh request", async () => {
        const refreshed = makeUser(300);
        let resolveRefresh!: (value: User) => void;
        const { manager, setUser } = makeManager({
            getUser: vi.fn(async () => makeUser(20)),
            signinSilent: vi.fn(
                () =>
                    new Promise<User>((resolve) => {
                        resolveRefresh = resolve;
                    }),
            ),
        });
        setUser(makeUser(20));
        const onUserChanged = vi.fn();
        const session = new OidcSession(manager, onUserChanged);
        const requests = Array.from({ length: 8 }, () =>
            session.accessToken("/"),
        );
        await Promise.resolve();
        expect(manager.signinSilent).toHaveBeenCalledOnce();

        resolveRefresh(refreshed);
        await expect(Promise.all(requests)).resolves.toEqual(
            Array(8).fill(refreshed.access_token),
        );
        expect(onUserChanged).toHaveBeenCalledWith(refreshed);
    });

    it("uses the refresh token when the access token has already expired", async () => {
        const renewed = makeUser(300);
        const { manager, setUser } = makeManager({
            signinSilent: vi.fn(async () => renewed),
        });
        setUser(makeUser(-5));
        const session = new OidcSession(manager, vi.fn());

        await expect(session.accessToken("/")).resolves.toBe(
            renewed.access_token,
        );
        expect(manager.signinSilent).toHaveBeenCalledExactlyOnceWith({
            forceIframeAuth: false,
        });
        expect(manager.signinRedirect).not.toHaveBeenCalled();
    });

    it("does not use an expired access token when no refresh token is available", async () => {
        const { manager, setUser } = makeManager();
        setUser(
            new User({
                access_token: "expired-access-token",
                token_type: "Bearer",
                expires_at: Math.floor(Date.now() / 1_000) - 5,
                profile: {
                    sub: "keycloak-subject",
                    iss: "http://localhost:8180/realms/personal-assistant-local",
                    aud: "personal-assistant-web",
                    exp: Math.floor(Date.now() / 1_000) - 5,
                    iat: Math.floor(Date.now() / 1_000) - 305,
                },
            }),
        );
        const session = new OidcSession(manager, vi.fn());

        await expect(session.accessToken("/settings")).rejects.toThrow(
            "A new Keycloak sign-in is required.",
        );
        expect(manager.signinSilent).not.toHaveBeenCalled();
        expect(manager.signinRedirect).toHaveBeenCalledWith({
            state: { returnTo: "/settings" },
        });
    });

    it("clears memory and starts a fresh Keycloak authorization when refresh fails", async () => {
        const onUserChanged = vi.fn();
        const { manager, setUser } = makeManager({
            signinSilent: vi
                .fn()
                .mockRejectedValue(new Error("refresh rejected")),
        });
        setUser(makeUser(20));
        const session = new OidcSession(manager, onUserChanged);

        await expect(session.accessToken("/settings")).rejects.toThrow(
            "refresh rejected",
        );
        expect(manager.removeUser).toHaveBeenCalledOnce();
        expect(onUserChanged).toHaveBeenCalledWith(null);
        expect(manager.signinRedirect).toHaveBeenCalledWith({
            state: { returnTo: "/settings" },
        });
    });

    it("single-flights login redirect requests", async () => {
        let resolveRedirect!: () => void;
        const { manager } = makeManager({
            signinRedirect: vi.fn(
                () =>
                    new Promise<void>((resolve) => {
                        resolveRedirect = resolve;
                    }),
            ),
        });
        const session = new OidcSession(manager, vi.fn());
        const one = session.startLogin("/");
        const two = session.startLogin("/");
        expect(manager.signinRedirect).toHaveBeenCalledOnce();
        resolveRedirect();
        await Promise.all([one, two]);
    });
});
