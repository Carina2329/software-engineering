package com.campus.contest.ai.support;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 用户可读时间文本。
 *
 * <p>前端已经统一格式化了日期，但模型会照抄 facts 里的原始字符串，导致正文出现
 * {@code 2027-01-15T23:59+08:00} 这类 ISO 写法。这里提供两个入口：</p>
 * <ul>
 *   <li>{@link #readable(Object)}：生成 facts 时把时间转成「2027年1月15日 23:59」；</li>
 *   <li>{@link #normalize(String)}：后置守卫兜底，把模型正文里残留的 ISO 写法统一改写，
 *       只做格式变换，不改动任何数字。</li>
 * </ul>
 */
public final class UserTimeText {

    public static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");

    private static final DateTimeFormatter READABLE =
            DateTimeFormatter.ofPattern("yyyy年M月d日 HH:mm");

    private static final Pattern ISO_LIKE = Pattern.compile(
            "\\d{4}-\\d{2}-\\d{2}[T ]\\d{2}:\\d{2}(?::\\d{2})?(?:\\.\\d+)?(?:Z|[+-]\\d{2}:?\\d{2})?"
    );

    private UserTimeText() {
    }

    /**
     * 把时间值转成用户可读文本；非时间值原样（仅做 ISO 兜底改写）。
     */
    public static String readable(Object value) {
        if (value == null) {
            return null;
        }
        if (value instanceof OffsetDateTime offset) {
            return READABLE.format(offset.atZoneSameInstant(ZONE));
        }
        if (value instanceof ZonedDateTime zoned) {
            return READABLE.format(zoned.withZoneSameInstant(ZONE));
        }
        if (value instanceof LocalDateTime local) {
            return READABLE.format(local);
        }
        if (value instanceof LocalDate date) {
            return date.getYear() + "年" + date.getMonthValue() + "月" + date.getDayOfMonth() + "日";
        }
        return normalize(String.valueOf(value));
    }

    /**
     * 把文本中所有 ISO 日期时间改写为「yyyy年M月d日 HH:mm」，时区统一为北京时间。
     */
    public static String normalize(String text) {
        if (text == null || text.isEmpty()) {
            return text;
        }
        Matcher matcher = ISO_LIKE.matcher(text);
        StringBuilder builder = new StringBuilder(text.length());
        int last = 0;
        boolean changed = false;
        while (matcher.find()) {
            String replacement = toReadable(matcher.group());
            if (replacement == null) {
                continue;
            }
            builder.append(text, last, matcher.start()).append(replacement);
            last = matcher.end();
            changed = true;
        }
        if (!changed) {
            return text;
        }
        builder.append(text, last, text.length());
        return builder.toString();
    }

    private static String toReadable(String matched) {
        String iso = matched.replace(' ', 'T');
        try {
            if (hasOffset(iso)) {
                return READABLE.format(OffsetDateTime.parse(iso).atZoneSameInstant(ZONE));
            }
            String withoutSeconds = iso.length() >= 16 ? iso.substring(0, 16) : iso;
            return READABLE.format(LocalDateTime.parse(withoutSeconds));
        } catch (RuntimeException exception) {
            return null;
        }
    }

    private static boolean hasOffset(String iso) {
        return iso.endsWith("Z") || iso.matches(".*[+-]\\d{2}:?\\d{2}$");
    }
}
