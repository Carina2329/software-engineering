package com.campus.contest.common.log;

import java.util.Locale;

/**
 * 审计参数中的邮箱脱敏：保留首字母和域名，例如 student@example.com -> s***@example.com。
 */
public final class EmailMasker {

    private EmailMasker() {
    }

    public static String mask(String email) {
        if (email == null) {
            return null;
        }
        String normalized = email.trim().toLowerCase(Locale.ROOT);
        if (normalized.isEmpty()) {
            return normalized;
        }
        int at = normalized.lastIndexOf('@');
        if (at <= 0 || at == normalized.length() - 1) {
            return normalized.charAt(0) + "***";
        }
        return normalized.charAt(0) + "***" + normalized.substring(at);
    }
}
