import { useCallback, useEffect, useMemo, useState } from "react";
import type { ReactNode } from "react";
import type { User } from "oidc-client-ts";
import { createOidcSession, type OidcManagerPort } from "./OidcSession";
import { createUserManager } from "./oidcSettings";
import {
    AuthContext,
    type AuthStatus,
    type AuthContextValue,
} from "./AuthContext";

export function AuthProvider({
    children,
    manager: suppliedManager,
}: {
    children: ReactNode;
    manager?: OidcManagerPort;
}) {
    const [user, setUser] = useState<User | null>(null);
    const [status, setStatus] = useState<AuthStatus>("loading");
    const [error, setError] = useState<string | null>(null);
    const manager = useMemo(
        () => suppliedManager ?? createUserManager(),
        [suppliedManager],
    );
    const session = useMemo(
        () =>
            createOidcSession(manager, (nextUser) => {
                setUser(nextUser);
                setStatus(nextUser ? "authenticated" : "unauthenticated");
                setError(null);
            }),
        [manager],
    );

    useEffect(() => {
        let active = true;
        void session
            .currentUser()
            .then((current) => {
                if (active) {
                    setUser(current);
                    setStatus(current ? "authenticated" : "unauthenticated");
                }
            })
            .catch(() => {
                if (active) {
                    setStatus("error");
                    setError(
                        "The sign-in session could not be read. Start a new sign-in to continue.",
                    );
                }
            });
        return () => {
            active = false;
        };
    }, [session]);

    const startLogin = useCallback(
        async (returnTo?: string) => {
            setError(null);
            await session.startLogin(returnTo ?? "/");
        },
        [session],
    );

    const completeSignIn = useCallback(async () => {
        try {
            const result = await session.completeSignIn();
            return result.returnTo;
        } catch (cause) {
            setStatus("error");
            setError(
                cause instanceof Error
                    ? cause.message
                    : "Keycloak sign-in could not be completed.",
            );
            throw cause;
        }
    }, [session]);

    const accessToken = useCallback(
        async (returnTo?: string) => {
            try {
                return await session.accessToken(
                    returnTo ?? window.location.pathname,
                );
            } catch (cause) {
                setError(
                    cause instanceof Error
                        ? cause.message
                        : "Authentication needs to be renewed.",
                );
                throw cause;
            }
        },
        [session],
    );

    const logout = useCallback(async () => {
        try {
            await session.logout();
        } catch (cause) {
            setError(
                cause instanceof Error
                    ? cause.message
                    : "Keycloak logout could not be completed.",
            );
            setStatus("error");
        }
    }, [session]);

    const clearUnauthorized = useCallback(async () => {
        await session.clearAfterUnauthorized();
        setError(
            "The API did not accept this access token. Sign in again to continue.",
        );
    }, [session]);

    const value = useMemo<AuthContextValue>(
        () => ({
            status,
            user,
            error,
            startLogin,
            completeSignIn,
            accessToken,
            logout,
            clearUnauthorized,
        }),
        [
            status,
            user,
            error,
            startLogin,
            completeSignIn,
            accessToken,
            logout,
            clearUnauthorized,
        ],
    );

    return (
        <AuthContext.Provider value={value}>{children}</AuthContext.Provider>
    );
}
