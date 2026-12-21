package com.campus.contest.common.log;

import java.util.Locale;

/**
 * 审计参数中的邮箱脱敏工具。
 *
 * <p>认证、注册、找回密码等审计只允许保留可做人工定位的最小标识：本地部分仅保留首字符，
 * 域名保持不变，例如 {@code student@example.com -> s***@example.com}。该工具不负责
 * 校验邮箱格式，只保证无论输入是否规范，都不会把完整地址原样写入日志。</p>
 */
public final class EmailMasker {

    private EmailMasker() {
        // 纯静态工具类，禁止实例化。
    }

    /**
     * 返回日志展示用邮箱摘要。
     *
     * <p>处理顺序为：空值透传、去首尾空白、统一小写、按最后一个 @ 拆分。没有合法 @ 结构时
     * 仍只保留首字符加 ***，避免把疑似邮箱的原始内容直接返回。</p>
     */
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
