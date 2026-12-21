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

/**
 * 作品文件内容安全校验器。
 *
 * <p>上传阶段只保证文件名和基础摘要合法；在把文件正式关联到作品材料前，本类执行一次
 * “声明类型与真实内容一致”的校验，阻断只伪装扩展名或 MIME 的恶意文件。</p>
 *
 * <p>校验顺序固定：文件可见性与大小 -> 届次允许扩展名 -> MIME 与扩展名映射 -> 读取文件头
 * 魔数。任一环节不通过都在访问业务表之前返回明确错误；读取存储失败统一映射为内部错误，
 * 不把存储 key、SDK 异常或堆栈暴露给用户。</p>
 */
@Service
@RequiredArgsConstructor
public class WorkFileContentValidator {

    /** 文件本体所在存储；读取前 12 字节用于魔数识别。 */
    private final StorageService storageService;

    /**
     * 校验一个文件是否满足当前届次材料的类型和大小限制。
     *
     * @param file 已写入 file 表的元数据，必须属于当前存储且未删除
     * @param allowedExtensions 逗号分隔的允许扩展名，大小写不敏感
     * @param maxBytes 当前材料项允许的最大字节数，必须大于 0
     */
    public void validate(
            FileDO file,
            String allowedExtensions,
            long maxBytes
    ) {
        if (file == null || Integer.valueOf(1).equals(file.getDeleted())) {
            throw notFound();
        }
        // 所有后续判断都假定文件大小和扩展名可信，因此先拒绝空文件、负值和超限。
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
        // 不使用 Substring 拼下载名，也不用客户端传来的 Content-Type；只信任数据库中的
        // 服务端推导值和实际文件头。
        if (!allowed.contains(extension)) {
            throw invalid("文件扩展名不符合届次要求");
        }
        if (!mimeMatches(extension, file.getMimeType())) {
            throw invalid("文件 MIME 类型与扩展名不匹配");
        }
        byte[] header = readHeader(file);
        // 最小魔数集合只覆盖本项目允许的材料类型；不在默认分支放行任何未知扩展名。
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

    /**
     * 只读取文件开头的 12 个字节，不把整文件加载到内存。
     *
     * <p>InputStream 使用 try-with-resources 关闭；任何存储读取异常都转成内部错误，
     * 不向调用方泄露 bucket、相对路径或对象存储异常详情。</p>
     */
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

    /** 比较实际文件头是否以预期魔数开头，不做字符串解码，避免二进制内容误解码。 */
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

    /** 提取最后一个点之后的扩展名；缺失扩展名时直接拒绝，而不是默认按 octet-stream 通过。 */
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

    /**
     * 校验 MIME 与扩展名是否一致。
     *
     * <p>null/空/application/octet-stream 被视为未知 MIME，允许继续由魔数判断；
     * 其他明确 MIME 必须命中严格映射，避免 image/png 伪装为 pdf 等类型混淆。</p>
     */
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

    /** 400/10001 参数错误：文件类型或大小不符合材料要求。 */
    private BizException invalid(String message) {
        return new BizException(ErrorCode.INVALID_PARAM.getCode(), message);
    }

    /** 统一 404/40404：不区分文件不存在、已删除或对当前用户不可见。 */
    private BizException notFound() {
        return new BizException(
                ErrorCode.RESOURCE_NOT_FOUND.getCode(),
                "文件不存在或对当前用户不可见"
        );
    }
}
