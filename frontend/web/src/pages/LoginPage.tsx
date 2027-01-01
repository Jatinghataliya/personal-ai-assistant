import { LockKeyhole, Sparkles } from "lucide-react";
import { useLocation } from "react-router-dom";
import { useCallback, useEffect, useRef, useState } from "react";
import { useAuth } from "../auth/AuthContext";

export function LoginPage({ error: suppliedError }: { error?: string }) {
    const auth = useAuth();
    const { startLogin } = auth;
    const location = useLocation();
    const [starting, setStarting] = useState(false);
    const [loginError, setLoginError] = useState<string | null>(null);
    const attempted = useRef(false);
    const state = location.state as { returnTo?: string } | null;
    const error = suppliedError ?? loginError ?? auth.error;
    const returnTo = state?.returnTo ?? "/";

    const beginSignIn = useCallback(async () => {
        setStarting(true);
        try {
            await startLogin(returnTo);
        } catch (cause) {
            setLoginError(
                cause instanceof Error
                    ? cause.message
                    : "Keycloak sign-in could not be started.",
            );
            setStarting(false);
        }
    }, [startLogin, returnTo]);

    useEffect(() => {
        if (auth.status !== "unauthenticated" || error || attempted.current)
            return;
        attempted.current = true;
        void beginSignIn();
    }, [auth.status, beginSignIn, error]);

    return (
        <main className="login-screen">
            <section className="login-card" aria-labelledby="login-title">
                <div className="brand-mark brand-mark--large">
                    <Sparkles aria-hidden="true" size={22} />
                </div>
                <p className="eyebrow">PERSONAL ASSISTANT</p>
                <h1 id="login-title">A calmer place to think.</h1>
                <p className="login-copy">
                    Sign in to open your private workspace.
                </p>
                {error && (
                    <p className="notice notice--error" role="alert">
                        {error}
                    </p>
                )}
                {starting ? (
                    <p className="login-progress" role="status">
                        <LockKeyhole aria-hidden="true" size={15} /> Connecting
                        to Keycloak…
                    </p>
                ) : (
                    <button
                        className="button button--primary button--wide"
                        type="button"
                        onClick={() => void beginSignIn()}
                    >
                        <LockKeyhole aria-hidden="true" size={16} />
                        Continue with secure sign-in
                    </button>
                )}
                <p className="login-footnote">
                    Your account is protected by your organization’s identity
                    provider.
                </p>
            </section>
        </main>
    );
}
