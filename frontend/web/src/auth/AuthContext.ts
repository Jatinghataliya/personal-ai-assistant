import { createContext, useContext } from "react";
import type { User } from "oidc-client-ts";

export type AuthStatus =
    "loading" | "unauthenticated" | "authenticated" | "error";

export interface AuthContextValue {
    status: AuthStatus;
    user: User | null;
    error: string | null;
    startLogin(returnTo?: string): Promise<void>;
    completeSignIn(): Promise<string>;
    accessToken(returnTo?: string): Promise<string>;
    logout(): Promise<void>;
    clearUnauthorized(): Promise<void>;
}

export const AuthContext = createContext<AuthContextValue | null>(null);

export function useAuth(): AuthContextValue {
    const value = useContext(AuthContext);
    if (!value) {
        throw new Error("useAuth must be used inside AuthProvider.");
    }
    return value;
}
