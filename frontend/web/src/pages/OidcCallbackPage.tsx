import { useLocation } from "react-router-dom";
import { FullPageStatus } from "../components/FullPageStatus";
import { useAuth } from "../auth/AuthContext";
import { LoginPage } from "./LoginPage";

export function OidcCallbackPage() {
    const location = useLocation();
    const auth = useAuth();
    const error = new URLSearchParams(location.search).has("error");

    if (error)
        return (
            <LoginPage error="Keycloak could not complete sign-in. Please try again." />
        );
    if (auth.status === "error")
        return (
            <LoginPage
                error={
                    auth.error ??
                    "Keycloak could not complete sign-in. Please try again."
                }
            />
        );
    return <FullPageStatus label="Completing secure sign-in" />;
}
