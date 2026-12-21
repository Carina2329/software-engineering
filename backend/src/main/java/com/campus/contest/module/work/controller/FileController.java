package com.campus.contest.module.work.controller;

import com.campus.contest.common.BizException;
import com.campus.contest.common.ErrorCode;
import com.campus.contest.common.Result;
import com.campus.contest.module.work.dto.BatchUploadResponse;
import com.campus.contest.module.work.dto.FileUploadResult;
import com.campus.contest.module.work.entity.FileDO;
import com.campus.contest.module.work.service.FileAccessGuard;
import com.campus.contest.module.work.service.FileService;
import com.campus.contest.storage.StorageService;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.io.InputStream;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.List;

/**
 * 文件上传、删除和断点续传下载 HTTP 入口。
 *
 * <p>职责边界：</p>
 * <ul>
 *   <li>EP-045 批量小文件：把多文件交给 FileService，由实现保证每个文件独立事务和失败隔离；</li>
 *   <li>EP-051 删除：数据库逻辑删除与存储清理由 Service 控制，Controller 不直接访问存储；</li>
 *   <li>EP-050 下载：校验资源归属后按 HTTP Range 输出 200 或 206，支持大文件断点下载。</li>
 * </ul>
 *
 * <p>方法级权限只解决垂直权限；上传人、队伍、教师、评委和赛事范围等水平权限由
 * FileAccessGuard 在读取文件前判断，失败统一伪装为 404，避免探测文件是否存在。</p>
 */
@RestController
@RequestMapping("/api/v1/files")
public class FileController {

    private final FileService fileService;
    private final StorageService storageService;
    private final FileAccessGuard fileAccessGuard;

    /** Controller 只组合三个服务端口，不直接进行事务、存储或权限范围判断。 */
    public FileController(FileService fileService,
                          StorageService storageService,
                          FileAccessGuard fileAccessGuard) {
        this.fileService = fileService;
        this.storageService = storageService;
        this.fileAccessGuard = fileAccessGuard;
    }

    /**
     * EP-045 批量上传小文件。
     *
     * <p>批次的成功数和失败数由 Service 返回的逐文件结果计算。某一个文件的唯一键冲突或
     * 内容校验失败只体现在该文件结果中，不应让整个 HTTP 批次失败。</p>
     */
    @PostMapping("/batch")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAuthority('file:upload')")
    public Result<BatchUploadResponse> batchUpload(
            @RequestParam("files") List<MultipartFile> files,
            @RequestParam(value = "purpose", required = false) String purpose) {
        List<FileUploadResult> results = fileService.batchUpload(files, purpose);
        BatchUploadResponse response = new BatchUploadResponse();
        response.setResults(results);
        response.setSuccessCount((int) results.stream().filter(FileUploadResult::isSuccess).count());
        response.setFailureCount(results.size() - response.getSuccessCount());
        return Result.ok(response);
    }

    /**
     * EP-051 删除未被引用文件。
     *
     * <p>未登录或不是上传人/管理员时按不可见处理；已被作品版本引用时由 Service 返回业务冲突，
     * 不能删除仍被业务数据使用的存储对象。</p>
     */
    @DeleteMapping("/{fileId}")
    @PreAuthorize("hasAuthority('file:delete')")
    public Result<Void> delete(@PathVariable Long fileId) {
        fileService.deleteUnreferenced(fileId);
        return Result.ok(null);
    }

    /**
     * EP-050 断点续传下载。
     *
     * <p>Range 只支持单段 {@code bytes=start-end} / {@code bytes=start-} / {@code bytes=-suffix}。
     * 以 bytes= 开头但格式错误或范围越界返回 416，不读取存储；合法 Range 返回 206 和 Content-Range。
     * 完整文件使用 200，并始终返回 Accept-Ranges: bytes 与安全编码后的下载文件名。</p>
     */
    @GetMapping("/{fileId}/content")
    @PreAuthorize("hasAuthority('file:download')")
    public void download(@PathVariable Long fileId,
                         @RequestHeader(value = "Range", required = false) String rangeHeader,
                         HttpServletResponse response) {
        FileDO file = fileService.getById(fileId);
        if (file == null || Integer.valueOf(1).equals(file.getDeleted())) {
            throw new BizException(ErrorCode.RESOURCE_NOT_FOUND.getCode(), "资源不存在或对当前用户不可见");
        }

        // EP-050 资源归属检查：非上传人且非管理员访问他人文件按不可见处理
        String downloadName = fileAccessGuard.requireDownloadable(file);

        long length = file.getFileSize() == null ? 0L : file.getFileSize();
        if (length <= 0) {
            throw new BizException(ErrorCode.RESOURCE_NOT_FOUND.getCode(), "资源不存在或对当前用户不可见");
        }

        long start = 0;
        long end = length - 1;
        boolean partial = false;

        // 只解析单段 Range。多段 Range 需要 multipart/byteranges，本项目不会产生该格式，
        // 为避免解析歧义直接按非法范围处理更安全。
        if (rangeHeader != null && rangeHeader.startsWith("bytes=")) {
            String spec = rangeHeader.substring("bytes=".length()).trim();
            String[] parts = spec.split("-", -1);
            try {
                if (parts[0].isEmpty()) {
                    // bytes=-N 表示最后 N 个字节；超过文件长度时从 0 开始。
                    long suffix = Long.parseLong(parts[1]);
                    start = Math.max(0, length - suffix);
                } else {
                    start = Long.parseLong(parts[0]);
                    if (parts.length > 1 && !parts[1].isEmpty()) {
                        end = Math.min(Long.parseLong(parts[1]), length - 1);
                    }
                }
            } catch (NumberFormatException e) {
                rangeNotSatisfiable(response, length);
                return;
            }
            if (start < 0 || start > end || start >= length) {
                // 416 必须携带 "bytes */总长度"，便于客户端判断边界并重新请求。
                rangeNotSatisfiable(response, length);
                return;
            }
            partial = true;
        }

        // 计算实际输出字节数；使用 skipNBytes 精确跳到 Range 起点，不能依赖 skip 的短读行为。
        long count = end - start + 1;
        response.setHeader("Accept-Ranges", "bytes");
        response.setContentType(file.getMimeType() != null ? file.getMimeType() : "application/octet-stream");
        response.setHeader("Content-Disposition",
                "attachment; filename*=UTF-8''" + encode(downloadName));
        response.setContentLengthLong(count);

        if (partial) {
            response.setStatus(HttpStatus.PARTIAL_CONTENT.value());
            response.setHeader("Content-Range", "bytes " + start + "-" + end + "/" + length);
        } else {
            response.setStatus(HttpStatus.OK.value());
        }

        try (InputStream in = storageService.open(file.getStoragePath())) {
            in.skipNBytes(start);
            byte[] buffer = new byte[8192];
            long remaining = count;
            while (remaining > 0) {
                int read = in.read(buffer, 0, (int) Math.min(buffer.length, remaining));
                if (read < 0) {
                    break;
                }
                response.getOutputStream().write(buffer, 0, read);
                remaining -= read;
            }
            response.flushBuffer();
        } catch (Exception e) {
            // 响应头可能已经写出，无法可靠切换为统一 JSON；用 500 表示下载流中断，避免伪装为完整文件。
            response.setStatus(HttpStatus.INTERNAL_SERVER_ERROR.value());
        }
    }

    /** 返回 416 并在 Content-Range 中暴露真实文件长度，不返回存储路径或内部对象 key。 */
    private void rangeNotSatisfiable(HttpServletResponse response, long length) {
        response.setStatus(HttpStatus.REQUESTED_RANGE_NOT_SATISFIABLE.value());
        response.setHeader("Content-Range", "bytes */" + length);
    }

    /**
     * 按 RFC 5987 方式编码 UTF-8 文件名。
     *
     * <p>URLEncoder 会把空格编码成 {@code +}，在 filename* 中必须改回 {@code %20}，
     * 否则部分浏览器会显示成加号。</p>
     */
    private String encode(String name) {
        if (name == null) {
            return "download";
        }
        return URLEncoder.encode(name, StandardCharsets.UTF_8).replace("+", "%20");
    }
}
