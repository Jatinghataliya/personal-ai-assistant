import {
    ApiError,
    getCurrentAuthorization,
    getCurrentProfile,
} from "../services/identityApi";
import type { AccessTokenProvider } from "../services/identityApi";
import type { IdentityAuthorization, IdentityState } from "./types";

function deniedState(error: ApiError): IdentityState {
    if (error.code === "IDENTITY_NOT_PROVISIONED") {
        return { kind: "unprovisioned" };
    }
    if (error.code === "ACCOUNT_NOT_ACTIVE") {
        return { kind: "disabled", status: "DISABLED" };
    }
    return { kind: "access-denied", message: error.message };
}

export async function loadIdentity(
    getAccessToken: AccessTokenProvider,
): Promise<IdentityState> {
    let authorization: IdentityAuthorization;
    try {
        authorization = await getCurrentAuthorization(getAccessToken);
    } catch (cause) {
        if (cause instanceof ApiError && cause.status === 403) {
            return deniedState(cause);
        }
        if (cause instanceof ApiError && cause.status === 401) {
            return {
                kind: "access-denied",
                message:
                    "The API rejected the access token. Sign in again to continue.",
            };
        }
        return {
            kind: "unavailable",
            message: "Your identity details are temporarily unavailable.",
        };
    }

    if (authorization.status === "UNPROVISIONED") {
        return { kind: "unprovisioned" };
    }
    if (authorization.status !== "ACTIVE") {
        return { kind: "disabled", status: authorization.status };
    }

    try {
        const profile = await getCurrentProfile(getAccessToken);
        return { kind: "active", profile, authorization };
    } catch (cause) {
        if (cause instanceof ApiError && cause.status === 403) {
            return deniedState(cause);
        }
        if (cause instanceof ApiError && cause.status === 401) {
            return {
                kind: "access-denied",
                message:
                    "The API rejected the access token. Sign in again to continue.",
            };
        }
        return {
            kind: "unavailable",
            message: "Your profile could not be loaded right now.",
        };
    }
}
