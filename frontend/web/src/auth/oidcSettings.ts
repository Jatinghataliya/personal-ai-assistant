import {
    InMemoryWebStorage,
    type SigninSilentArgs,
    UserManager,
    WebStorageStateStore,
} from "oidc-client-ts";

/** oidc-client-ts 3.5.0 uses a refresh token unless iframe auth is forced. */
export const refreshTokenRenewalArgs: SigninSilentArgs = {
    forceIframeAuth: false,
};

type OidcPublicEnv = Pick<
    ImportMetaEnv,
    | "VITE_OIDC_AUTHORITY"
    | "VITE_OIDC_CLIENT_ID"
    | "VITE_OIDC_REDIRECT_URI"
    | "VITE_OIDC_POST_LOGOUT_REDIRECT_URI"
>;

export function createOidcSettings(env: OidcPublicEnv = import.meta.env) {
    const requiredSettings = {
        authority: env.VITE_OIDC_AUTHORITY,
        client_id: env.VITE_OIDC_CLIENT_ID,
        redirect_uri: env.VITE_OIDC_REDIRECT_URI,
        post_logout_redirect_uri: env.VITE_OIDC_POST_LOGOUT_REDIRECT_URI,
    };
    for (const [key, value] of Object.entries(requiredSettings)) {
        if (!value) {
            throw new Error(`Missing public OIDC setting: ${key}`);
        }
    }
    return {
        ...requiredSettings,
        response_type: "code",
        scope: "openid profile email",
        automaticSilentRenew: false,
        monitorSession: false,
        revokeTokensOnSignout: true,
        userStore: new WebStorageStateStore({
            store: new InMemoryWebStorage(),
            prefix: "personal-assistant.user.",
        }),
        stateStore: new WebStorageStateStore({
            store: window.sessionStorage,
            prefix: "personal-assistant.oidc-state.",
        }),
    };
}

export function createUserManager(env?: OidcPublicEnv): UserManager {
    return new UserManager(createOidcSettings(env));
}
