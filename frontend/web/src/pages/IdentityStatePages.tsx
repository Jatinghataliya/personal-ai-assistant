import {
    AlertCircle,
    LogOut,
    RefreshCw,
    ShieldAlert,
    ShieldQuestion,
} from "lucide-react";
import type { ReactNode } from "react";

function StatePage({
    icon,
    eyebrow,
    title,
    message,
    children,
}: {
    icon: ReactNode;
    eyebrow: string;
    title: string;
    message: string;
    children?: ReactNode;
}) {
    return (
        <main className="state-screen">
            <section className="state-card">
                <div className="state-icon">{icon}</div>
                <p className="eyebrow">{eyebrow}</p>
                <h1>{title}</h1>
                <p className="state-copy">{message}</p>
                {children}
            </section>
        </main>
    );
}

export function AccountUnprovisionedPage({ onLogout }: { onLogout(): void }) {
    return (
        <StatePage
            icon={<ShieldQuestion size={22} />}
            eyebrow="ACCOUNT SETUP"
            title="Your account is not provisioned yet"
            message="Your Keycloak sign-in succeeded, but an application owner still needs to provision your Personal Assistant profile."
        >
            <button className="button button--secondary" onClick={onLogout}>
                <LogOut size={16} aria-hidden="true" /> Sign out
            </button>
        </StatePage>
    );
}

export function DisabledAccountPage({
    status,
    onLogout,
}: {
    status: string;
    onLogout(): void;
}) {
    return (
        <StatePage
            icon={<ShieldAlert size={22} />}
            eyebrow="ACCESS PAUSED"
            title="This application account is unavailable"
            message={`Your application account status is ${status.toLowerCase()}. Contact an owner if you think this is unexpected.`}
        >
            <button className="button button--secondary" onClick={onLogout}>
                <LogOut size={16} aria-hidden="true" /> Sign out
            </button>
        </StatePage>
    );
}

export function IdentityUnavailablePage({
    message,
    onRetry,
}: {
    message: string;
    onRetry(): void;
}) {
    return (
        <StatePage
            icon={<AlertCircle size={22} />}
            eyebrow="TEMPORARY ISSUE"
            title="We couldn’t load your account"
            message={message}
        >
            <button className="button button--secondary" onClick={onRetry}>
                <RefreshCw size={16} aria-hidden="true" /> Try again
            </button>
        </StatePage>
    );
}

export function AccountUnavailablePage({
    message,
    onSignIn,
}: {
    message: string;
    onSignIn(): void;
}) {
    return (
        <StatePage
            icon={<ShieldAlert size={22} />}
            eyebrow="SIGN-IN CHECK"
            title="Your session needs attention"
            message={message}
        >
            <button className="button button--primary" onClick={onSignIn}>
                <RefreshCw size={16} aria-hidden="true" /> Sign in again
            </button>
        </StatePage>
    );
}
