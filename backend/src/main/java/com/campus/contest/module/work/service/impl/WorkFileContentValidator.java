package com.campus.contest.module.work.service.impl;

import com.campus.contest.common.BizException;
import com.campus.contest.common.ErrorCode;
import com.campus.contest.module.work.entity.FileDO;
import com.campus.contest.module.work.enums.WorkFileType;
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
            WorkFileType type,
            String allowedExtensions,
            int maxMb
    ) {
        if (file == null || Integer.valueOf(1).equals(file.getDeleted())) {
            throw notFound();
        }
        if (file.getFileSize() == null || file.getFileSize() <= 0) {
            throw invalid("文件内容为空");
        }
        if (file.getFileSize() > (long) maxMb * 1024L * 1024L) {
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
        if (type == WorkFileType.CODE_ARCHIVE && !"zip".equals(extension)) {
            throw invalid("代码包只允许 ZIP");
        }
        byte[] header = readHeader(file);
        boolean valid = switch (extension) {
            case "pdf" -> startsWith(header, new byte[]{'%', 'P', 'D', 'F', '-'});
            case "zip", "docx" -> startsWith(header, new byte[]{'P', 'K'});
            case "doc" -> startsWith(header, new byte[]{
                    (byte) 0xD0, (byte) 0xCF, (byte) 0x11, (byte) 0xE0,
                    (byte) 0xA1, (byte) 0xB1, (byte) 0x1A, (byte) 0xE1
            });
            default -> false;
        };
        if (!valid) {
            throw invalid("文件内容与扩展名不匹配");
        }
    }

    private byte[] readHeader(FileDO file) {
        try (InputStream input = storageService.open(file.getStoragePath())) {
            return input.readNBytes(8);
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
