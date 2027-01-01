import {
    ArrowUpRight,
    Check,
    MessageSquareText,
    ShieldCheck,
    Sparkles,
    UserRound,
} from "lucide-react";
import { Link } from "react-router-dom";
import type { IdentityProfile } from "../identity/types";
import { AccountMenuAction } from "../layouts/AppShell";

export function WorkspacePage({
    profile,
    roles,
}: {
    profile: IdentityProfile;
    roles: string[];
}) {
    const name =
        profile.displayName?.trim() || profile.email?.split("@")[0] || "there";
    return (
        <div className="page-content">
            <section className="page-heading">
                <div>
                    <p className="eyebrow">YOUR PERSONAL WORKSPACE</p>
                    <h1>Welcome back, {name}</h1>
                    <p className="page-subtitle">
                        A focused space for the work and ideas you bring here.
                    </p>
                </div>
                <span className="role-chip">
                    <ShieldCheck aria-hidden="true" size={14} />{" "}
                    {roles.includes("OWNER")
                        ? "Owner"
                        : roles.includes("ADMIN")
                          ? "Admin"
                          : "Member"}
                </span>
            </section>

            <section
                className="workspace-welcome"
                aria-labelledby="welcome-title"
            >
                <div className="welcome-copy">
                    <span className="welcome-kicker">
                        <span className="welcome-kicker-dot" /> WORKSPACE READY
                    </span>
                    <h2 id="welcome-title">Make room for your next thought.</h2>
                    <p>
                        Your conversations will live here when that feature is
                        available.
                    </p>
                </div>
                <div className="welcome-art" aria-hidden="true">
                    <span className="art-ring art-ring--one" />
                    <span className="art-ring art-ring--two" />
                    <span className="art-core">
                        <Sparkles size={20} strokeWidth={1.7} />
                    </span>
                </div>
            </section>

            <section className="section-heading">
                <div>
                    <h2>Conversations</h2>
                    <p>Private threads for your work with the assistant.</p>
                </div>
                <span className="coming-soon-label">COMING SOON</span>
            </section>
            <section className="empty-state" aria-label="No conversations yet">
                <div className="empty-icon">
                    <MessageSquareText size={19} aria-hidden="true" />
                </div>
                <h3>No conversations yet</h3>
                <p>
                    Conversation creation is planned for a later milestone. Your
                    workspace will stay empty until it is ready.
                </p>
                <span className="empty-confirmation">
                    <Check size={14} aria-hidden="true" /> No sample or
                    generated activity
                </span>
            </section>

            <section className="account-preview">
                <div className="account-preview-icon">
                    <UserRound size={18} aria-hidden="true" />
                </div>
                <div className="account-preview-copy">
                    <h2>Account</h2>
                    <p>{profile.email || "Your profile is active"}</p>
                </div>
                <Link className="text-link" to="/settings">
                    View profile <ArrowUpRight size={15} aria-hidden="true" />
                </Link>
            </section>
        </div>
    );
}

export function AccountPage({
    profile,
    roles,
    onLogout,
}: {
    profile: IdentityProfile;
    roles: string[];
    onLogout(): void;
}) {
    return (
        <div className="page-content account-page">
            <section className="page-heading">
                <div>
                    <p className="eyebrow">PREFERENCES</p>
                    <h1>Account</h1>
                    <p className="page-subtitle">
                        Your application profile and access.
                    </p>
                </div>
            </section>
            <section
                className="profile-panel"
                aria-labelledby="profile-heading"
            >
                <div className="profile-panel-heading">
                    <div className="profile-avatar">
                        <UserRound size={22} aria-hidden="true" />
                    </div>
                    <div>
                        <h2 id="profile-heading">Profile information</h2>
                        <p>Managed by your application identity.</p>
                    </div>
                </div>
                <dl className="profile-details">
                    <div>
                        <dt>Display name</dt>
                        <dd>{profile.displayName || "Not provided"}</dd>
                    </div>
                    <div>
                        <dt>Email</dt>
                        <dd>{profile.email || "Not provided"}</dd>
                    </div>
                    <div>
                        <dt>Account status</dt>
                        <dd>
                            <span className="status-pill">
                                <span /> Active
                            </span>
                        </dd>
                    </div>
                    <div>
                        <dt>Application role</dt>
                        <dd>
                            {roles.length
                                ? roles.map((role) => (
                                      <span
                                          className="role-chip role-chip--small"
                                          key={role}
                                      >
                                          {role}
                                      </span>
                                  ))
                                : "No application roles"}
                        </dd>
                    </div>
                </dl>
                <p className="profile-note">
                    Profile details are read-only in this milestone.
                    Authentication credentials and password settings are managed
                    by Keycloak.
                </p>
                <div className="profile-actions">
                    <AccountMenuAction onLogout={onLogout} />
                </div>
            </section>
        </div>
    );
}
