import { beforeEach, describe, expect, it, vi } from "vitest";
import { ApiError } from "../services/identityApi";
import {
    getCurrentAuthorization,
    getCurrentProfile,
} from "../services/identityApi";
import { loadIdentity } from "./loadIdentity";

vi.mock("../services/identityApi", async (importOriginal) => {
    const actual =
        await importOriginal<typeof import("../services/identityApi")>();
    return {
        ...actual,
        getCurrentAuthorization: vi.fn(),
        getCurrentProfile: vi.fn(),
    };
});

const authorization = vi.mocked(getCurrentAuthorization);
const profile = vi.mocked(getCurrentProfile);
const getAccessToken = async () => "access-token-sentinel";

describe("explicit application identity states", () => {
    beforeEach(() => {
        vi.resetAllMocks();
    });

    it("represents a signed-in identity that has not been provisioned", async () => {
        authorization.mockResolvedValue({
            userId: null,
            status: "UNPROVISIONED",
            roles: [],
            updatedAt: null,
        });
        await expect(loadIdentity(getAccessToken)).resolves.toEqual({
            kind: "unprovisioned",
        });
        expect(profile).not.toHaveBeenCalled();
    });

    it("loads profile and authoritative application roles only for an active identity", async () => {
        authorization.mockResolvedValue({
            userId: "owner-id",
            status: "ACTIVE",
            roles: ["USER", "OWNER"],
            updatedAt: "2027-01-01T00:00:00Z",
        });
        profile.mockResolvedValue({
            userId: "owner-id",
            email: "owner@example.test",
            displayName: "Owner",
            status: "ACTIVE",
            createdAt: "2027-01-01T00:00:00Z",
            updatedAt: "2027-01-01T00:00:00Z",
        });

        const state = await loadIdentity(getAccessToken);
        expect(state.kind).toBe("active");
        if (state.kind === "active") {
            expect(state.profile.displayName).toBe("Owner");
            expect(state.authorization.roles).toContain("OWNER");
        }
    });

    it("represents disabled identities separately from unprovisioned identities", async () => {
        authorization.mockResolvedValue({
            userId: "disabled-id",
            status: "DISABLED",
            roles: [],
            updatedAt: null,
        });
        await expect(loadIdentity(getAccessToken)).resolves.toEqual({
            kind: "disabled",
            status: "DISABLED",
        });
        expect(profile).not.toHaveBeenCalled();
    });

    it("maps only known Identity error codes to account lifecycle states", async () => {
        authorization.mockRejectedValueOnce(
            new ApiError("not provisioned", 403, "IDENTITY_NOT_PROVISIONED"),
        );
        authorization.mockRejectedValueOnce(
            new ApiError("disabled", 403, "ACCOUNT_NOT_ACTIVE"),
        );
        authorization.mockRejectedValueOnce(
            new ApiError("other forbidden request", 403, "OWNER_ROLE_REQUIRED"),
        );

        await expect(loadIdentity(getAccessToken)).resolves.toEqual({
            kind: "unprovisioned",
        });
        await expect(loadIdentity(getAccessToken)).resolves.toEqual({
            kind: "disabled",
            status: "DISABLED",
        });
        await expect(loadIdentity(getAccessToken)).resolves.toEqual({
            kind: "access-denied",
            message: "other forbidden request",
        });
    });

    it("treats an API 401 as an authentication rejection and never reads profile data", async () => {
        authorization.mockRejectedValue(
            new ApiError("invalid token", 401, "invalid_token"),
        );
        await expect(loadIdentity(getAccessToken)).resolves.toEqual({
            kind: "access-denied",
            message:
                "The API rejected the access token. Sign in again to continue.",
        });
        expect(profile).not.toHaveBeenCalled();
    });

    it("represents network and Identity Service failures as unavailable", async () => {
        authorization.mockRejectedValue(
            new ApiError("offline", 0, "NETWORK_ERROR"),
        );
        await expect(loadIdentity(getAccessToken)).resolves.toEqual({
            kind: "unavailable",
            message: "Your identity details are temporarily unavailable.",
        });
    });
});
