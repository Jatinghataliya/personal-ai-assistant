import {
    BrowserRouter,
    Navigate,
    Route,
    Routes,
    useLocation,
    useNavigate,
} from "react-router-dom";
import { useCallback, useEffect, useRef, useState } from "react";
import type { ReactNode } from "react";
import { AuthProvider } from "../auth/AuthProvider";
import { useAuth } from "../auth/AuthContext";
import type { OidcManagerPort } from "../auth/OidcSession";
import { loadIdentity } from "../identity/loadIdentity";
import type { IdentityProfile, IdentityState } from "../identity/types";
import {
    AccountUnavailablePage,
    AccountUnprovisionedPage,
    DisabledAccountPage,
    IdentityUnavailablePage,
} from "../pages/IdentityStatePages";
import { LoginPage } from "../pages/LoginPage";
import { OidcCallbackPage } from "../pages/OidcCallbackPage";
import { AccountPage, WorkspacePage } from "../pages/WorkspacePages";
import { AppShell } from "../layouts/AppShell";
import { FullPageStatus } from "../components/FullPageStatus";
import type { AccessTokenProvider } from "../services/apiClient";

function ProtectedIdentity({
    children,
}: {
    children(
        profile: IdentityProfile,
        roles: string[],
        getAccessToken: AccessTokenProvider,
        onAuthenticationExpired: () => void,
    ): ReactNode;
}) {
    const auth = useAuth();
    const location = useLocation();
    const { status, accessToken } = auth;
    const { clearUnauthorized, startLogin } = auth;
    const getAccessToken = useCallback(
        () => accessToken(location.pathname),
        [accessToken, location.pathname],
    );
    const onAuthenticationExpired = useCallback(() => {
        void clearUnauthorized().then(() => startLogin(location.pathname));
    }, [clearUnauthorized, startLogin, location.pathname]);
    const [retry, setRetry] = useState(0);
    const [result, setResult] = useState<{
        key: string;
        identity: IdentityState;
    } | null>(null);
    const subject = auth.user?.profile.sub;
    const identityKey = `${subject ?? "anonymous"}:${location.pathname}:${retry}`;
    const identity =
        result?.key === identityKey
            ? result.identity
            : { kind: "loading" as const };

    useEffect(() => {
        if (status !== "authenticated" || !subject) {
            return;
        }
        let active = true;
        void loadIdentity(getAccessToken)
            .then((next) => {
                if (active) setResult({ key: identityKey, identity: next });
            })
            .catch(() => {
                if (active)
                    setResult({
                        key: identityKey,
                        identity: {
                            kind: "unavailable",
                            message:
                                "Your identity details are temporarily unavailable.",
                        },
                    });
            });
        return () => {
            active = false;
        };
    }, [status, getAccessToken, identityKey, location.pathname, subject]);

    if (identity.kind === "loading") {
        return <FullPageStatus label="Loading your account" />;
    }
    if (identity.kind === "unprovisioned") {
        return <AccountUnprovisionedPage onLogout={() => void auth.logout()} />;
    }
    if (identity.kind === "disabled") {
        return (
            <DisabledAccountPage
                status={identity.status}
                onLogout={() => void auth.logout()}
            />
        );
    }
    if (identity.kind === "unavailable") {
        return (
            <IdentityUnavailablePage
                message={identity.message}
                onRetry={() => setRetry((value) => value + 1)}
            />
        );
    }
    if (identity.kind === "access-denied") {
        return (
            <AccountUnavailablePage
                message={identity.message}
                onSignIn={() =>
                    void auth
                        .clearUnauthorized()
                        .then(() => auth.startLogin(location.pathname))
                }
            />
        );
    }
    return <>{children(identity.profile, identity.authorization.roles, getAccessToken, onAuthenticationExpired)}</>;
}

function ProtectedRoute({ children }: { children: React.ReactNode }) {
    const auth = useAuth();
    const location = useLocation();
    if (auth.status === "loading")
        return <FullPageStatus label="Restoring your secure session" />;
    if (auth.status === "error") {
        return (
            <LoginPage
                error={auth.error ?? "Sign-in could not be completed."}
            />
        );
    }
    if (auth.status === "unauthenticated") {
        return (
            <Navigate
                to="/login"
                replace
                state={{ returnTo: `${location.pathname}${location.search}` }}
            />
        );
    }
    return <>{children}</>;
}

function ApplicationRoutes() {
    const auth = useAuth();

    return (
        <Routes>
            <Route path="/login" element={<LoginPage />} />
            <Route path="/auth/callback" element={<OidcCallbackPage />} />
            <Route
                path="/"
                element={
                    <ProtectedRoute>
                        <ProtectedIdentity>
                            {(profile, roles, getAccessToken, onAuthenticationExpired) => (
                                <AppShell profile={profile} roles={roles}>
                                    <WorkspacePage
                                        profile={profile}
                                        roles={roles}
                                        getAccessToken={getAccessToken}
                                        onAuthenticationExpired={onAuthenticationExpired}
                                    />
                                </AppShell>
                            )}
                        </ProtectedIdentity>
                    </ProtectedRoute>
                }
            />
            <Route
                path="/settings"
                element={
                    <ProtectedRoute>
                        <ProtectedIdentity>
                            {(profile, roles) => (
                                <AppShell profile={profile} roles={roles}>
                                    <AccountPage
                                        profile={profile}
                                        roles={roles}
                                        onLogout={() => void auth.logout()}
                                    />
                                </AppShell>
                            )}
                        </ProtectedIdentity>
                    </ProtectedRoute>
                }
            />
            <Route path="*" element={<Navigate to="/" replace />} />
        </Routes>
    );
}

function RoutedApplication({ manager }: { manager?: OidcManagerPort }) {
    const navigate = useNavigate();
    return (
        <AuthProvider manager={manager}>
            <CallbackNavigation
                onComplete={(path) => navigate(path, { replace: true })}
            />
            <ApplicationRoutes />
        </AuthProvider>
    );
}

function CallbackNavigation({
    onComplete,
}: {
    onComplete(path: string): void;
}) {
    const auth = useAuth();
    const location = useLocation();
    const callbackStarted = useRef(false);
    const { status, completeSignIn } = auth;
    useEffect(() => {
        if (location.pathname !== "/auth/callback") return;
        if (new URLSearchParams(location.search).has("error")) return;
        if (status !== "unauthenticated") return;
        if (callbackStarted.current) return;
        callbackStarted.current = true;
        void completeSignIn()
            .then(onComplete)
            .catch(() => undefined);
    }, [
        status,
        completeSignIn,
        location.pathname,
        location.search,
        onComplete,
    ]);
    return null;
}

export function App({ manager }: { manager?: OidcManagerPort } = {}) {
    return (
        <BrowserRouter>
            <RoutedApplication manager={manager} />
        </BrowserRouter>
    );
}
