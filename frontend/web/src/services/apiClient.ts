export type AccessTokenProvider = () => Promise<string>;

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

function apiBaseUrl(): string {
    const value = import.meta.env.VITE_API_BASE_URL;
    if (!value) {
        throw new Error("Missing public API setting: VITE_API_BASE_URL");
    }
    return value;
}

export async function apiRequest<T>(
    path: string,
    method: "GET" | "POST" | "PATCH" | "DELETE",
    getAccessToken: AccessTokenProvider,
    body?: unknown,
    timeoutMs = 8_000,
    extraHeaders: Record<string, string> = {},
): Promise<T> {
    let token: string;
    try {
        token = await getAccessToken();
    } catch {
        throw new ApiError(
            "A valid sign-in is required before requesting application data.",
            401,
            "AUTHENTICATION_REQUIRED",
        );
    }
    if (!token.trim()) {
        throw new ApiError(
            "A valid sign-in is required before requesting application data.",
            401,
            "AUTHENTICATION_REQUIRED",
        );
    }

    const controller = new AbortController();
    const timer = window.setTimeout(() => controller.abort(), timeoutMs);
    try {
        const response = await fetch(`${apiBaseUrl()}${path}`, {
            method,
            credentials: "omit",
            headers: {
                Accept: "application/json",
                Authorization: `Bearer ${token}`,
                ...(body === undefined
                    ? {}
                    : { "Content-Type": "application/json" }),
                ...extraHeaders,
            },
            ...(body === undefined ? {} : { body: JSON.stringify(body) }),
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
        if (response.status === 204) return undefined as T;
        return (await response.json()) as T;
    } catch (cause) {
        if (cause instanceof ApiError) throw cause;
        if (cause instanceof DOMException && cause.name === "AbortError") {
            throw new ApiError("The API request timed out.", 0, "REQUEST_TIMEOUT");
        }
        throw new ApiError(
            "The application API could not be reached.",
            0,
            "NETWORK_ERROR",
        );
    } finally {
        window.clearTimeout(timer);
    }
}
