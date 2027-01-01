import {
    LogOut,
    MessageSquareText,
    Plus,
    Settings2,
    Sparkles,
    FolderKanban,
} from "lucide-react";
import { NavLink } from "react-router-dom";
import type { ReactNode } from "react";
import type { IdentityProfile } from "../identity/types";

function displayName(profile: IdentityProfile): string {
    return profile.displayName?.trim() || profile.email || "Your account";
}

export function AppShell({
    profile,
    roles,
    children,
}: {
    profile: IdentityProfile;
    roles: string[];
    children: ReactNode;
}) {
    return (
        <div className="app-shell">
            <aside className="sidebar" aria-label="Workspace navigation">
                <div className="brand-lockup">
                    <span className="brand-mark">
                        <Sparkles aria-hidden="true" size={17} />
                    </span>
                    <span className="brand-name">Personal Assistant</span>
                </div>

                <button
                    className="button button--new"
                    type="button"
                    disabled
                    aria-describedby="new-conversation-help"
                >
                    <Plus aria-hidden="true" size={16} />
                    <span>New conversation</span>
                    <span className="soon-pill">Soon</span>
                </button>
                <span id="new-conversation-help" className="sr-only">
                    Conversation creation will be available in a later
                    milestone.
                </span>

                <div className="nav-group-label">WORKSPACE</div>
                <nav className="primary-nav" aria-label="Primary">
                    <NavLink
                        to="/"
                        end
                        className={({ isActive }) =>
                            `nav-item${isActive ? " nav-item--active" : ""}`
                        }
                    >
                        <MessageSquareText aria-hidden="true" size={17} />
                        <span>Conversations</span>
                    </NavLink>
                    <span
                        className="nav-item nav-item--disabled"
                        aria-disabled="true"
                        title="Projects are planned for a later milestone"
                    >
                        <FolderKanban aria-hidden="true" size={17} />
                        <span>Projects</span>
                        <span className="nav-coming-soon">Soon</span>
                    </span>
                </nav>

                <div className="sidebar-spacer" />
                <NavLink
                    to="/settings"
                    className={({ isActive }) =>
                        `nav-item${isActive ? " nav-item--active" : ""}`
                    }
                >
                    <Settings2 aria-hidden="true" size={17} />
                    <span>Settings</span>
                </NavLink>
                <div className="sidebar-account">
                    <div className="avatar" aria-hidden="true">
                        {displayName(profile).slice(0, 1).toUpperCase()}
                    </div>
                    <div className="account-summary">
                        <span className="account-name">
                            {displayName(profile)}
                        </span>
                        <span className="account-email">
                            {profile.email || "Profile active"}
                        </span>
                    </div>
                    <span className="account-role">
                        {roles.includes("OWNER")
                            ? "OWNER"
                            : roles.includes("ADMIN")
                              ? "ADMIN"
                              : "USER"}
                    </span>
                </div>
            </aside>

            <div className="workspace-column">
                <header className="topbar">
                    <div className="breadcrumb">
                        <span>Workspace</span>
                        <span className="breadcrumb-divider">/</span>
                        <strong>Personal</strong>
                    </div>
                    <div className="topbar-right">
                        <span className="secure-label">
                            <span className="secure-dot" /> Private workspace
                        </span>
                    </div>
                </header>
                <main className="workspace-main">{children}</main>
            </div>
        </div>
    );
}

export function AccountMenuAction({ onLogout }: { onLogout(): void }) {
    return (
        <button className="menu-action" type="button" onClick={onLogout}>
            <LogOut aria-hidden="true" size={15} /> Sign out
        </button>
    );
}
