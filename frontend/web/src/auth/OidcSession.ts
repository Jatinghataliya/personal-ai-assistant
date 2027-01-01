import type { SigninSilentArgs, User } from "oidc-client-ts";
import { refreshTokenRenewalArgs } from "./oidcSettings";

export interface OidcManagerPort {
    getUser(): Promise<User | null>;
    signinRedirect(args?: { state?: unknown }): Promise<void>;
    signinRedirectCallback(): Promise<User>;
    signinSilent(args?: SigninSilentArgs): Promise<User | null>;
    signoutRedirect(): Promise<void>;
    removeUser(): Promise<void>;
}

export class OidcSession {
    private refreshInFlight: Promise<User> | null = null;
    private loginInFlight: Promise<void> | null = null;

    constructor(
        private readonly manager: OidcManagerPort,
        private readonly onUserChanged: (user: User | null) => void,
        private readonly refreshWindowSeconds = 60,
    ) {}

    async currentUser(): Promise<User | null> {
        return this.manager.getUser();
    }

    async startLogin(returnTo = "/"): Promise<void> {
        if (this.loginInFlight) {
            return this.loginInFlight;
        }
        this.loginInFlight = this.manager
            .signinRedirect({ state: { returnTo } })
            .finally(() => {
                this.loginInFlight = null;
            });
        return this.loginInFlight;
    }

    async completeSignIn(): Promise<{ user: User; returnTo: string }> {
        const user = await this.manager.signinRedirectCallback();
        this.onUserChanged(user);
        const returnTo =
            typeof user.state === "object" &&
            user.state !== null &&
            "returnTo" in user.state &&
            typeof user.state.returnTo === "string" &&
            user.state.returnTo.startsWith("/")
                ? user.state.returnTo
                : "/";
        return { user, returnTo };
    }

    async accessToken(returnTo = "/"): Promise<string> {
        const user = await this.manager.getUser();
        if (!user) {
            await this.reauthenticate(returnTo);
            throw new Error("A new Keycloak sign-in is required.");
        }
        if (
            user.expired ||
            (typeof user.expires_in === "number" &&
                user.expires_in <= this.refreshWindowSeconds)
        ) {
            if (!user.refresh_token) {
                await this.reauthenticate(returnTo);
                throw new Error("A new Keycloak sign-in is required.");
            }
            const renewed = await this.refresh(returnTo);
            return renewed.access_token;
        }
        return user.access_token;
    }

    async logout(): Promise<void> {
        this.onUserChanged(null);
        await this.manager.signoutRedirect();
    }

    async clearAfterUnauthorized(): Promise<void> {
        await this.manager.removeUser();
        this.onUserChanged(null);
    }

    private refresh(returnTo: string): Promise<User> {
        if (this.refreshInFlight) {
            return this.refreshInFlight;
        }
        const pending = this.manager
            .signinSilent(refreshTokenRenewalArgs)
            .then((user) => {
                if (!user || user.expired) {
                    throw new Error(
                        "Keycloak did not return a valid refreshed session.",
                    );
                }
                this.onUserChanged(user);
                return user;
            })
            .catch(async (error: unknown) => {
                await this.manager.removeUser();
                this.onUserChanged(null);
                await this.startLogin(returnTo);
                throw error;
            });
        this.refreshInFlight = pending.finally(() => {
            this.refreshInFlight = null;
        });
        return this.refreshInFlight;
    }

    private reauthenticate(returnTo: string): Promise<void> {
        return this.manager.removeUser().then(() => {
            this.onUserChanged(null);
            return this.startLogin(returnTo);
        });
    }
}

export function createOidcSession(
    manager: OidcManagerPort,
    onUserChanged: (user: User | null) => void,
) {
    return new OidcSession(manager, onUserChanged);
}
