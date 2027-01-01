import type { IdentityAuthorization, IdentityProfile } from "../identity/types";
import { apiRequest } from "./apiClient";
import type { AccessTokenProvider } from "./apiClient";
export type { AccessTokenProvider } from "./apiClient";
export { ApiError } from "./apiClient";

export function getCurrentAuthorization(
    getAccessToken: AccessTokenProvider,
): Promise<IdentityAuthorization> {
    return apiRequest("/api/v1/identity/me/authorization", "GET", getAccessToken);
}

export function getCurrentProfile(
    getAccessToken: AccessTokenProvider,
): Promise<IdentityProfile> {
    return apiRequest("/api/v1/identity/me", "GET", getAccessToken);
}
