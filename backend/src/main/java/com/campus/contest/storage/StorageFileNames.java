package com.campus.contest.storage;

import org.springframework.http.MediaTypeFactory;

import java.util.Locale;
import java.util.regex.Pattern;

/**
 * 文件展示名与存储路径的解耦规则。
 *
 * <p>原始文件名只用于数据库展示、下载名和 MIME 推导，任何存储 key 都不得直接拼接原始文件名。
 * 该工具在“接受上传”和“推导类型”两个入口复用，统一拒绝三类危险输入：路径分隔符、
 * 控制字符以及恶意扩展名。</p>
 *
 * <p>允许的扩展名必须严格匹配 {@code ^\\.[A-Za-z0-9]{1,10}$}；扩展名仅用于类型白名单判断，
 * 最终对象路径由 UUID 生成，即使扩展名合法也不会进入存储 key。</p>
 */
public final class StorageFileNames {

    /** 展示名长度上限，与 file.original_name VARCHAR(255) 和 OpenAPI 契约一致。 */
    private static final int MAX_FILE_NAME_LENGTH = 255;
    /** 只允许点号后跟 1～10 位 ASCII 字母数字，防止 "pdf/../../other" 被误当扩展名。 */
    private static final Pattern SAFE_EXTENSION = Pattern.compile("\\.[A-Za-z0-9]{1,10}");

    private StorageFileNames() {
        // 纯静态安全规则工具类，禁止实例化。
    }

    /**
     * 校验用于展示和临时保存的文件名。
     *
     * <p>拒绝空值、过长、单点/双点、正反斜杠和所有 ISO 控制字符（包括 NUL、换行）。
     * 校验按 Unicode 代码点遍历，不会把代理对拆开处理。</p>
     *
     * @return 原始文件名
     * @throws IllegalArgumentException 文件名包含路径、控制字符或超出长度限制
     */
    public static String requireSafeOriginalName(String fileName) {
        if (fileName == null || fileName.isBlank() || fileName.length() > MAX_FILE_NAME_LENGTH) {
            throw new IllegalArgumentException("文件名不能为空且不能超过 255 个字符");
        }
        if (".".equals(fileName) || "..".equals(fileName)) {
            throw new IllegalArgumentException("文件名不合法");
        }
        for (int offset = 0; offset < fileName.length(); ) {
            int codePoint = fileName.codePointAt(offset);
            if (codePoint == '/' || codePoint == '\\' || Character.isISOControl(codePoint)) {
                throw new IllegalArgumentException("文件名不能包含路径分隔符或控制字符");
            }
            offset += Character.charCount(codePoint);
        }
        return fileName;
    }

    /**
     * 返回可安全用于类型判断的小写扩展名；没有扩展名或后缀不合规时返回空串。
     *
     * <p>该方法是“静默降级”形式：非法文件名直接返回空串，供 MIME 推导等非拒绝场景使用。
     * 上传初始化仍必须调用 {@link #requireSafeOriginalName(String)} 显式拒绝坏文件名。</p>
     */
    public static String safeExtension(String fileName) {
        try {
            requireSafeOriginalName(fileName);
        } catch (IllegalArgumentException exception) {
            return "";
        }
        int index = fileName.lastIndexOf('.');
        if (index <= 0 || index == fileName.length() - 1) {
            return "";
        }
        String extension = fileName.substring(index);
        return SAFE_EXTENSION.matcher(extension).matches()
                ? extension.toLowerCase(Locale.ROOT)
                : "";
    }

    /**
     * 仅在扩展名安全且 Spring MediaTypeFactory 能识别时推导 MIME。
     *
     * <p>不采用客户端上传的 Content-Type 作为权威值，避免通过伪造 MIME 绕过文件校验。
     * 无法识别或文件名非法时返回 null，由调用方按未知类型处理。</p>
     */
    public static String detectMimeType(String fileName) {
        try {
            requireSafeOriginalName(fileName);
        } catch (IllegalArgumentException exception) {
            return null;
        }
        if (safeExtension(fileName).isEmpty()) {
            return null;
        }
        return MediaTypeFactory.getMediaType(fileName)
                .map(mediaType -> mediaType.toString())
                .orElse(null);
    }
}
