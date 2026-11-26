package com.rankauth.auth;

public enum AuthStage {
    /** Just joined: restricted while the account lookup is in flight. */
    PENDING,
    /** Brand-new player, needs to run /register <şifre> <email>. */
    AWAITING_REGISTER,
    /** Legacy stage from the e-mail code flow, no longer entered. */
    AWAITING_CODE,
    /** Registered previously, needs to run /login <şifre>. */
    AWAITING_LOGIN,
    /** Fully authenticated, unrestricted. */
    AUTHENTICATED
}
