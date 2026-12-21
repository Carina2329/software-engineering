package com.campus.contest.security;

/**
 * 安全入口记录的原因分类；仅用于日志，不进入响应。
 */
public enum SecurityErrorReason {
    UNAUTHENTICATED,
    TOKEN_MALFORMED,
    TOKEN_EXPIRED_OR_REVOKED,
    AUTH_DEPENDENCY_UNAVAILABLE,
    ACCESS_DENIED,
    AUTHENTICATION_ERROR
}
