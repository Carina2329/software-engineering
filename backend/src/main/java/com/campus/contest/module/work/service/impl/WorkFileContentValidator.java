package com.campus.contest.module.work.service.impl;

import com.campus.contest.common.BizException;
import com.campus.contest.common.ErrorCode;
import com.campus.contest.module.work.entity.FileDO;
import com.campus.contest.storage.StorageService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.io.InputStream;
import java.util.Arrays;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class WorkFileContentValidator {

    private final StorageService storageService;

    public void validate(
            FileDO file,
            String allowedExtensions,
            long maxBytes
    ) {
        if (file == null || Integer.valueOf(1).equals(file.getDeleted())) {
            throw notFound();
        }
        if (file.getFileSize() == null || file.getFileSize() <= 0) {
            throw invalid("文件内容为空");
        }
        if (maxBytes <= 0 || file.getFileSize() > maxBytes) {
            throw invalid("文件大小超过届次限制");
        }
        String extension = extensionOf(file.getOriginalName());
        Set<String> allowed = Arrays.stream((allowedExtensions == null ? "" : allowedExtensions)
                        .split(","))
                .map(String::trim)
                .map(value -> value.toLowerCase(Locale.ROOT))
                .filter(value -> !value.isBlank())
                .collect(Collectors.toSet());
        if (!allowed.contains(extension)) {
            throw invalid("文件扩展名不符合届次要求");
        }
        if (!mimeMatches(extension, file.getMimeType())) {
            throw invalid("文件 MIME 类型与扩展名不匹配");
        }
        byte[] header = readHeader(file);
        boolean recognized = switch (extension) {
            case "pdf" -> startsWith(header, new byte[]{'%', 'P', 'D', 'F', '-'});
            case "zip", "docx", "xlsx", "pptx" ->
                    startsWith(header, new byte[]{'P', 'K'});
            case "doc", "xls", "ppt" -> startsWith(header, new byte[]{
                    (byte) 0xD0, (byte) 0xCF, (byte) 0x11, (byte) 0xE0,
                    (byte) 0xA1, (byte) 0xB1, (byte) 0x1A, (byte) 0xE1
            });
            case "png" -> startsWith(header, new byte[]{
                    (byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A
            });
            case "jpg", "jpeg" -> startsWith(header, new byte[]{
                    (byte) 0xFF, (byte) 0xD8, (byte) 0xFF
            });
            case "gif" -> startsWith(header, new byte[]{'G', 'I', 'F', '8'});
            case "mp4" -> header.length >= 8
                    && header[4] == 'f' && header[5] == 't'
                    && header[6] == 'y' && header[7] == 'p';
            default -> false;
        };
        if (!recognized) {
            throw invalid("文件内容与扩展名不匹配");
        }
    }

    private byte[] readHeader(FileDO file) {
        try (InputStream input = storageService.open(file.getStoragePath())) {
            return input.readNBytes(12);
        } catch (Exception exception) {
            throw new BizException(
                    ErrorCode.INTERNAL_ERROR.getCode(),
                    "无法读取文件内容进行类型校验"
            );
        }
    }

    private boolean startsWith(byte[] actual, byte[] expected) {
        if (actual.length < expected.length) {
            return false;
        }
        for (int i = 0; i < expected.length; i++) {
            if (actual[i] != expected[i]) {
                return false;
            }
        }
        return true;
    }

    private String extensionOf(String fileName) {
        if (fileName == null) {
            throw invalid("文件名称缺失");
        }
        int index = fileName.lastIndexOf('.');
        if (index < 0 || index == fileName.length() - 1) {
            throw invalid("文件缺少扩展名");
        }
        return fileName.substring(index + 1).toLowerCase(Locale.ROOT);
    }

    private boolean mimeMatches(String extension, String mimeType) {
        if (mimeType == null || mimeType.isBlank()
                || "application/octet-stream".equalsIgnoreCase(mimeType)) {
            return true;
        }
        String normalized = mimeType.toLowerCase(Locale.ROOT);
        return switch (extension) {
            case "pdf" -> normalized.equals("application/pdf");
            case "zip" -> normalized.equals("application/zip")
                    || normalized.equals("application/x-zip-compressed");
            case "doc" -> normalized.equals("application/msword");
            case "docx" -> normalized.equals(
                    "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
            );
            case "xls" -> normalized.equals("application/vnd.ms-excel");
            case "xlsx" -> normalized.equals(
                    "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
            );
            case "ppt" -> normalized.equals("application/vnd.ms-powerpoint");
            case "pptx" -> normalized.equals(
                    "application/vnd.openxmlformats-officedocument.presentationml.presentation"
            );
            case "png" -> normalized.equals("image/png");
            case "jpg", "jpeg" -> normalized.equals("image/jpeg");
            case "gif" -> normalized.equals("image/gif");
            case "mp4" -> normalized.equals("video/mp4");
            default -> false;
        };
    }

    private BizException invalid(String message) {
        return new BizException(ErrorCode.INVALID_PARAM.getCode(), message);
    }

    private BizException notFound() {
        return new BizException(
                ErrorCode.RESOURCE_NOT_FOUND.getCode(),
                "文件不存在或对当前用户不可见"
        );
    }
}
