package com.campus.contest.storage;

import org.springframework.http.MediaTypeFactory;

import java.util.Locale;
import java.util.regex.Pattern;

/**
 * 文件展示名与存储路径的解耦规则。
 *
 * <p>原始文件名只用于数据库展示和 MIME 推导，任何存储 key 都不得直接拼接原始文件名。</p>
 */
public final class StorageFileNames {

    private static final int MAX_FILE_NAME_LENGTH = 255;
    private static final Pattern SAFE_EXTENSION = Pattern.compile("\\.[A-Za-z0-9]{1,10}");

    private StorageFileNames() {
    }

    /**
     * 校验用于展示和临时保存的文件名。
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
     * 仅在扩展名安全且 Spring 能识别时推导 MIME。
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
