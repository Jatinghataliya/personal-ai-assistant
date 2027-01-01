import type { IdentityAuthorization, IdentityProfile } from "../identity/types";

function apiBaseUrl(): string {
    const value = import.meta.env.VITE_API_BASE_URL;
    if (!value)
        throw new Error("Missing public API setting: VITE_API_BASE_URL");
    return value;
}

export class ApiError extends Error {
    constructor(
        message: string,
        readonly status: number,
        readonly code: string | null,
    ) {
        super(message);
        this.name = "ApiError";
    }
}

async function get<T>(
    path: string,
    token: string,
    timeoutMs = 8_000,
): Promise<T> {
    const controller = new AbortController();
    const timer = window.setTimeout(() => controller.abort(), timeoutMs);
    try {
        const response = await fetch(`${apiBaseUrl()}${path}`, {
            method: "GET",
            credentials: "omit",
            headers: {
                Accept: "application/json",
                Authorization: `Bearer ${token}`,
            },
            signal: controller.signal,
        });
        if (!response.ok) {
            const problem = (await response.json().catch(() => ({}))) as {
                detail?: string;
                code?: string;
            };
            throw new ApiError(
                problem.detail ?? `The API returned ${response.status}.`,
                response.status,
                problem.code ?? null,
            );
        }
        return (await response.json()) as T;
    } catch (cause) {
        if (cause instanceof ApiError) {
            throw cause;
        }
        if (cause instanceof DOMException && cause.name === "AbortError") {
            throw new ApiError(
                "The identity request timed out.",
                0,
                "REQUEST_TIMEOUT",
            );
        }
        throw new ApiError(
            "The Identity Service could not be reached.",
            0,
            "NETWORK_ERROR",
        );
    } finally {
        window.clearTimeout(timer);
    }
}

export function getCurrentAuthorization(
    token: string,
): Promise<IdentityAuthorization> {
    return get("/api/v1/identity/me/authorization", token);
}

export function getCurrentProfile(token: string): Promise<IdentityProfile> {
    return get("/api/v1/identity/me", token);
}
