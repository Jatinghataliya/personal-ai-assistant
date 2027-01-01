export type ApplicationAccountStatus =
    "PENDING" | "ACTIVE" | "DISABLED" | "DELETED";
export type ApplicationRole = "USER" | "OWNER" | "ADMIN";

export interface IdentityProfile {
    userId: string;
    email: string | null;
    displayName: string | null;
    status: ApplicationAccountStatus;
    createdAt: string;
    updatedAt: string;
}

export interface IdentityAuthorization {
    userId: string | null;
    status: "UNPROVISIONED" | ApplicationAccountStatus;
    roles: ApplicationRole[];
    updatedAt: string | null;
}

export type IdentityState =
    | { kind: "loading" }
    | { kind: "unprovisioned" }
    | {
          kind: "active";
          profile: IdentityProfile;
          authorization: IdentityAuthorization;
      }
    | { kind: "disabled"; status: Exclude<ApplicationAccountStatus, "ACTIVE"> }
    | { kind: "unavailable"; message: string }
    | { kind: "access-denied"; message: string };
