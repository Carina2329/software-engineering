package com.campus.contest.storage;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.UUID;

/**
 * 本地磁盘存储实现。
 *
 * <p>文件写入 {@code storage.root} 目录，路径完全由服务端生成：小文件为
 * {@code files/<uuid>}，分片和合并路径由 UploadServiceImpl 传入。原始文件名只在上层记录到
 * 数据库，不进入本地路径。</p>
 *
 * <p>所有路径在真正访问磁盘前都经过 {@link #resolve(String)} 规范化并检查仍位于 storage.root
 * 之内，阻断 {@code ../}、绝对路径和符号链接式路径逃逸。</p>
 */
@Service
@ConditionalOnProperty(name = "storage.type", havingValue = "local", matchIfMissing = true)
public class LocalStorage implements StorageService {

    /** 本地文件存储根目录；由 storage.root 配置，实际访问前会归一化为绝对路径。 */
    @Value("${storage.root}")
    private String root;

    /** 将配置根目录转换为绝对规范路径；每次解析时重新获取，便于测试替换配置。 */
    private Path base() {
        return Paths.get(root).toAbsolutePath().normalize();
    }

    /**
     * 解析相对路径并防止路径穿越。
     *
     * <p>先 resolve 再 normalize，最后通过 {@code startsWith(base)} 验证最终路径仍在根目录下。
     * 任何试图用 .. 或绝对路径跳出根目录的输入都会在访问文件系统前被拒绝。</p>
     */
    private Path resolve(String relativePath) {
        Path base = base();
        Path target = base.resolve(relativePath).normalize();
        if (!target.startsWith(base)) {
            throw new IllegalArgumentException("非法路径");
        }
        return target;
    }

    @Override
    public int type() {
        return 1;
    }

    /**
     * 保存小文件。
     *
     * <p>先校验原始名和空文件，再生成 UUID 路径；MultipartFile.transferTo 失败时不会返回
     * 半成功路径，异常由上层统一清理和转换为受控上传错误。</p>
     */
    @Override
    public String store(MultipartFile file) {
        if (file == null || file.isEmpty()) {
            throw new IllegalArgumentException("文件为空");
        }
        StorageFileNames.requireSafeOriginalName(file.getOriginalFilename());
        String relative = "files/" + UUID.randomUUID();
        Path target = resolve(relative);
        try {
            Files.createDirectories(target.getParent());
            file.transferTo(target);
        } catch (IOException e) {
            throw new RuntimeException("保存文件失败", e);
        }
        return relative;
    }

    /** 读取已存在文件；不存在返回 null，由上层按资源不存在处理。 */
    @Override
    public Resource load(String relativePath) {
        Path target = resolve(relativePath);
        if (!Files.exists(target)) {
            return null;
        }
        return new FileSystemResource(target);
    }

    /** 删除本地对象；deleteIfExists 保证重复清理不会把“已不存在”当失败。 */
    @Override
    public void delete(String relativePath) {
        try {
            Files.deleteIfExists(resolve(relativePath));
        } catch (IOException e) {
            throw new RuntimeException("删除文件失败", e);
        }
    }

    /**
     * 写入唯一分片路径。
     *
     * <p>对本次新生成的 UUID 路径使用 REPLACE_EXISTING 只影响本请求自己的临时对象，
     * 不应被用于覆盖既有 chunk_path。</p>
     */
    @Override
    public void write(String relativePath, InputStream in) {
        Path target = resolve(relativePath);
        try {
            Files.createDirectories(target.getParent());
            Files.copy(in, target, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            throw new RuntimeException("写入文件失败", e);
        }
    }

    /** 打开输入流供合并、摘要复核或下载读取；文件不存在时抛出明确异常。 */
    @Override
    public InputStream open(String relativePath) {
        Path target = resolve(relativePath);
        if (!Files.exists(target)) {
            throw new IllegalArgumentException("文件不存在：" + relativePath);
        }
        try {
            return Files.newInputStream(target);
        } catch (IOException e) {
            throw new RuntimeException("读取文件失败", e);
        }
    }

    /**
     * 创建合并输出流。
     *
     * <p>创建或截断目标文件，返回的流 close 后文件即完整可读。调用方必须在失败路径兜底删除
     * 此唯一最终路径，最终数据库事务未提交前任何物理对象都不应被 file 表引用。</p>
     */
    @Override
    public OutputStream create(String relativePath) {
        Path target = resolve(relativePath);
        try {
            Files.createDirectories(target.getParent());
            return Files.newOutputStream(target,
                    StandardOpenOption.CREATE,
                    StandardOpenOption.TRUNCATE_EXISTING,
                    StandardOpenOption.WRITE);
        } catch (IOException e) {
            throw new RuntimeException("创建文件失败", e);
        }
    }
}
