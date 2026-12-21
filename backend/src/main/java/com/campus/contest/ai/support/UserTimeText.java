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

    /** 业务统一时区：北京时间，带偏移量的时间在展示前都转换到该时区。 */
    public static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");

    /** 用户可读时间格式：yyyy年M月d日 HH:mm。 */
    private static final DateTimeFormatter READABLE =
            DateTimeFormatter.ofPattern("yyyy年M月d日 HH:mm");

    /** 匹配 ISO 风格日期时间（含可选秒、小数秒与 Z/±HH:mm 偏移量）的正则。 */
    private static final Pattern ISO_LIKE = Pattern.compile(
            "\\d{4}-\\d{2}-\\d{2}[T ]\\d{2}:\\d{2}(?::\\d{2})?(?:\\.\\d+)?(?:Z|[+-]\\d{2}:?\\d{2})?"
    );

    /** 工具类禁止实例化。 */
    private UserTimeText() {
    }

    /**
     * 把时间值转成用户可读文本；非时间值原样（仅做 ISO 兜底改写）。
     */
    public static String readable(Object value) {
        // 空值直接返回 null
        if (value == null) {
            // 没有时间值，返回 null
            return null;
        }
        // 带时区偏移的时间：先换算到北京时间再格式化为可读文本
        if (value instanceof OffsetDateTime offset) {
            return READABLE.format(offset.atZoneSameInstant(ZONE));
        }
        // 带时区区域的时间：同样换算到北京时间后再格式化
        if (value instanceof ZonedDateTime zoned) {
            return READABLE.format(zoned.withZoneSameInstant(ZONE));
        }
        // 本地日期时间：本身无时区，直接按可读格式输出
        if (value instanceof LocalDateTime local) {
            return READABLE.format(local);
        }
        // 本地日期：拼成「yyyy年M月d日」形式
        if (value instanceof LocalDate date) {
            return date.getYear() + "年" + date.getMonthValue() + "月" + date.getDayOfMonth() + "日";
        }
        // 其它类型转成字符串后走 ISO 兜底改写
        return normalize(String.valueOf(value));
    }

    /**
     * 把文本中所有 ISO 日期时间改写为「yyyy年M月d日 HH:mm」，时区统一为北京时间。
     */
    public static String normalize(String text) {
        // 空值或空串直接原样返回
        if (text == null || text.isEmpty()) {
            // 直接返回原字符串，不做任何改写
            return text;
        }
        // 用正则匹配文本里所有 ISO 风格日期时间
        Matcher matcher = ISO_LIKE.matcher(text);
        // 按原文长度预分配结果缓冲区
        StringBuilder builder = new StringBuilder(text.length());
        // 记录上一次已复制到结果中的原文位置
        int last = 0;
        // 标记是否发生过替换，未发生替换时最终返回原字符串
        boolean changed = false;
        // 逐个处理每个匹配到的 ISO 时间片段
        while (matcher.find()) {
            // 尝试把匹配片段转换为可读格式
            String replacement = toReadable(matcher.group());
            // 转换失败（replacement 为 null）时跳过该片段，保留原文
            if (replacement == null) {
                // 跳过该匹配，继续处理下一个时间片段
                continue;
            }
            // 把上一次位置到当前匹配起点之间的原文，以及替换后的可读文本追加到结果
            builder.append(text, last, matcher.start()).append(replacement);
            // 更新已处理位置到当前匹配的末尾
            last = matcher.end();
            // 标记发生过替换
            changed = true;
        }
        // 没有任何替换时直接返回原字符串，避免无意义地重建内容
        if (!changed) {
            // 没有发生替换，原样返回未改写的文本
            return text;
        }
        // 把最后一个匹配片段之后的剩余原文追加到结果
        builder.append(text, last, text.length());
        // 返回替换完成后的文本
        return builder.toString();
    }

    /**
     * 把单个 ISO 日期时间字符串转换为可读格式。
     *
     * <p>把空格分隔符统一为 T；带时区偏移（含 Z）时按 OffsetDateTime 解析并转换到北京时间，
     * 无偏移时按本地时间直接解析（截取到分钟精度）。解析失败返回 null，
     * 由调用方保留原文不做替换。</p>
     */
    private static String toReadable(String matched) {
        // 把日期与时间之间的空格统一替换成 T，方便按 ISO 格式解析
        String iso = matched.replace(' ', 'T');
        // 解析失败会被 catch 捕获并返回 null
        try {
            // 带时区偏移（含 Z）的字符串按 OffsetDateTime 解析
            if (hasOffset(iso)) {
                // 解析后换算到北京时间并格式化为可读文本
                return READABLE.format(OffsetDateTime.parse(iso).atZoneSameInstant(ZONE));
            }
            // 无偏移时截取到分钟精度（前 16 位 yyyy-MM-ddTHH:mm），忽略秒和小数秒
            String withoutSeconds = iso.length() >= 16 ? iso.substring(0, 16) : iso;
            // 按本地时间解析后格式化为可读文本
            return READABLE.format(LocalDateTime.parse(withoutSeconds));
        } catch (RuntimeException exception) {
            // 解析失败返回 null，由调用方保留原文不做替换
            return null;
        }
    }

    /**
     * 判断 ISO 字符串是否携带时区信息（以 Z 结尾或带 ±HH:mm / ±HHmm 偏移）。
     */
    private static boolean hasOffset(String iso) {
        // 以 Z 结尾，或末尾是 ±HH:mm / ±HHmm 偏移量时，视为携带时区信息
        return iso.endsWith("Z") || iso.matches(".*[+-]\\d{2}:?\\d{2}$");
    }
}
