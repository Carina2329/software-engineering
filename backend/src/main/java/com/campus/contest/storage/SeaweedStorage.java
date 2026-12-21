package com.campus.contest.storage;

import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.io.InputStreamResource;
import org.springframework.core.io.Resource;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import org.springframework.web.multipart.MultipartFile;
import software.amazon.awssdk.auth.credentials.AnonymousCredentialsProvider;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.core.ResponseInputStream;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.http.urlconnection.UrlConnectionHttpClient;
import software.amazon.awssdk.http.ContentStreamProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.BucketAlreadyOwnedByYouException;
import software.amazon.awssdk.services.s3.model.CreateBucketRequest;
import software.amazon.awssdk.services.s3.model.DeleteObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectResponse;
import software.amazon.awssdk.services.s3.model.HeadBucketRequest;
import software.amazon.awssdk.services.s3.model.NoSuchBucketException;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;
import software.amazon.awssdk.services.s3.model.S3Exception;

import java.io.FilterOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardOpenOption;
import java.util.UUID;

/**
 * SeaweedFS S3 兼容存储实现。
 *
 * <p>S3 SDK 的 putObject 以整对象提交为主，不能用本地文件流边写边持久化。因此合并流程采用
 * “本地临时文件 → close 时 putObject”的方式：</p>
 * <ol>
 *   <li>{@link #create(String, Runnable)} 创建本地临时文件并返回包装流；</li>
 *   <li>调用方写满临时文件后 close，内部执行 putObject；</li>
 *   <li>上传临时文件时通过 {@link ProgressInputStream} 按真实网络读取进度回调心跳；</li>
 *   <li>无论 putObject 成功还是失败，finally 都删除本地临时文件。</li>
 * </ol>
 *
 * <p>对象 key 只接受服务端生成的相对路径，并在访问 S3 前规范化并拒绝 {@code ..}。
 * 该实现可在无身份认证的本地 SeaweedFS 上运行，也支持通过 access/secret key 访问受保护的 S3。</p>
 */
@Slf4j
@Service
@ConditionalOnProperty(name = "storage.type", havingValue = "seaweedfs")
public class SeaweedStorage implements StorageService {

    /** SeaweedFS 的 S3 兼容接口地址，路径风格请求会发送到该 endpoint。 */
    @Value("${storage.seaweedfs.endpoint:http://127.0.0.1:8333}")
    private String endpoint;

    /** 保存所有 contest 对象的 bucket；启动时不存在会自动创建。 */
    @Value("${storage.seaweedfs.bucket:contest-files}")
    private String bucket;

    /** S3 签名要求的 region；本地 SeaweedFS 可使用默认 us-east-1。 */
    @Value("${storage.seaweedfs.region:us-east-1}")
    private String region;

    /** S3 访问凭据；access-key 与 secret-key 必须同时配置或同时留空。 */
    @Value("${storage.seaweedfs.access-key:}")
    private String accessKey;

    @Value("${storage.seaweedfs.secret-key:}")
    private String secretKey;

    /** 合并大文件的本地临时目录；只在 putObject 前短暂使用，finally 会清理临时文件。 */
    @Value("${storage.seaweedfs.temp-dir:D:/codex/storage/seaweed-temp}")
    private String tempDir;

    /** 线程安全的 AWS SDK S3 客户端，应用关闭时在 @PreDestroy 释放。 */
    private S3Client s3;

    /**
     * 初始化 S3 客户端并确保 bucket 存在。
     *
     * <p>凭据采用成对校验：只配一个时启动失败；两个都不配使用 AnonymousCredentialsProvider，
     * 适配本地无认证 SeaweedFS。路径风格寻址固定开启，以兼容本地对象服务和自定义 bucket host。</p>
     */
    @PostConstruct
    void init() {
        var builder = S3Client.builder()
                .endpointOverride(URI.create(endpoint))
                .region(Region.of(region))
                .forcePathStyle(true)
                .httpClientBuilder(UrlConnectionHttpClient.builder());

        if (StringUtils.hasText(accessKey) || StringUtils.hasText(secretKey)) {
            if (!StringUtils.hasText(accessKey) || !StringUtils.hasText(secretKey)) {
                throw new IllegalStateException("SeaweedFS access-key 和 secret-key 必须同时配置");
            }
            builder.credentialsProvider(StaticCredentialsProvider.create(
                    AwsBasicCredentials.create(accessKey, secretKey)));
        } else {
            builder.credentialsProvider(AnonymousCredentialsProvider.create());
        }

        s3 = builder.build();
        ensureBucket();
        log.info("SeaweedFS 存储已启用：endpoint={}，bucket={}", endpoint, bucket);
    }

    /** Spring 容器关闭时释放 S3 HTTP 客户端资源，避免优雅停机阶段线程泄漏。 */
    @PreDestroy
    void close() {
        if (s3 != null) {
            s3.close();
        }
    }

    @Override
    public int type() {
        return 2;
    }

    /**
     * 保存小文件。
     *
     * <p>MultipartFile 先落到本地临时文件，再通过 RequestBody.fromFile 上传到 S3，finally 删除
     * 临时文件。返回的 key 由服务端 UUID 生成，不暴露原始文件名。</p>
     */
    @Override
    public String store(MultipartFile file) {
        if (file == null || file.isEmpty()) {
            throw new IllegalArgumentException("文件为空");
        }
        StorageFileNames.requireSafeOriginalName(file.getOriginalFilename());
        String relativePath = "files/" + UUID.randomUUID();
        Path temp = null;
        try {
            Path directory = tempDirectory();
            temp = Files.createTempFile(directory, "upload-", ".part");
            file.transferTo(temp);
            putObject(relativePath, temp, file.getContentType());
            return relativePath;
        } catch (IOException e) {
            throw new RuntimeException("保存上传临时文件失败", e);
        } finally {
            deleteTemp(temp);
        }
    }

    /**
     * 读取对象资源。
     *
     * <p>NoSuchKey/404 统一返回 null，其他 S3 错误向上包装为受控运行时异常。返回的
     * InputStreamResource 由调用方负责关闭，不能在这里提前消费或关闭底层响应流。</p>
     */
    @Override
    public Resource load(String relativePath) {
        String key = normalizeKey(relativePath);
        try {
            ResponseInputStream<GetObjectResponse> in = s3.getObject(GetObjectRequest.builder()
                    .bucket(bucket)
                    .key(key)
                    .build());
            return new InputStreamResource(in) {
                @Override
                public long contentLength() {
                    return in.response().contentLength();
                }

                @Override
                public String getFilename() {
                    return Paths.get(key).getFileName().toString();
                }
            };
        } catch (NoSuchKeyException e) {
            return null;
        } catch (S3Exception e) {
            if (e.statusCode() == 404) {
                return null;
            }
            throw storageError("读取文件", e);
        }
    }

    /** 删除对象；S3 deleteObject 对不存在的 key 通常幂等，404 不单独抛出。 */
    @Override
    public void delete(String relativePath) {
        try {
            s3.deleteObject(DeleteObjectRequest.builder()
                    .bucket(bucket)
                    .key(normalizeKey(relativePath))
                    .build());
        } catch (S3Exception e) {
            throw storageError("删除文件", e);
        }
    }

    /**
     * 把输入流整体写入对象。
     *
     * <p>当前用于分片字节数组和小型流写入，因此允许 readAllBytes；大文件合并必须走
     * {@link #create(String, Runnable)} 的临时文件路径，避免把 5 GiB 文件一次性放入堆内存。</p>
     */
    @Override
    public void write(String relativePath, InputStream in) {
        try {
            byte[] bytes = in.readAllBytes();
            putObject(relativePath, bytes, null);
        } catch (IOException e) {
            throw new RuntimeException("读取待上传内容失败", e);
        }
    }

    /** 打开对象输入流，供合并读取分片、复核摘要或下载输出。 */
    @Override
    public InputStream open(String relativePath) {
        try {
            return s3.getObject(GetObjectRequest.builder()
                    .bucket(bucket)
                    .key(normalizeKey(relativePath))
                    .build());
        } catch (NoSuchKeyException e) {
            throw new IllegalArgumentException("文件不存在：" + relativePath);
        } catch (S3Exception e) {
            if (e.statusCode() == 404) {
                throw new IllegalArgumentException("文件不存在：" + relativePath);
            }
            throw storageError("读取文件", e);
        }
    }

    /** 不观察进度的合并输出流工厂，转发到带回调实现并传 null。 */
    @Override
    public OutputStream create(String relativePath) {
        return create(relativePath, null);
    }

    /**
     * 创建用于合并的延迟上传输出流。
     *
     * <p>写数据阶段只落本地临时文件；close 时先关闭文件流，再 putObject。若 putObject 抛异常，
     * 包装为 IOException 让上层进入合并失败/清理分支；临时文件始终在 finally 中删除。</p>
     */
    @Override
    public OutputStream create(String relativePath, Runnable onProgress) {
        String key = normalizeKey(relativePath);
        try {
            Path directory = Paths.get(tempDir).toAbsolutePath().normalize();
            Files.createDirectories(directory);
            Path temp = Files.createTempFile(directory, "merge-", ".part");
            OutputStream fileOut = Files.newOutputStream(temp,
                    StandardOpenOption.CREATE,
                    StandardOpenOption.TRUNCATE_EXISTING,
                    StandardOpenOption.WRITE);
            return new UploadOnCloseOutputStream(fileOut, temp, key, onProgress);
        } catch (IOException e) {
            throw new RuntimeException("创建临时合并文件失败", e);
        }
    }

    /** 检查 bucket 是否存在，不存在则创建；404 是官方 SDK 在部分 S3 实现上的等价信号。 */
    private void ensureBucket() {
        try {
            s3.headBucket(HeadBucketRequest.builder().bucket(bucket).build());
        } catch (NoSuchBucketException e) {
            createBucket();
        } catch (S3Exception e) {
            if (e.statusCode() == 404) {
                createBucket();
            } else {
                throw storageError("检查存储桶", e);
            }
        }
    }

    /** 创建 bucket，并吸收并发初始化时可能出现的 BucketAlreadyOwnedByYouException。 */
    private void createBucket() {
        try {
            s3.createBucket(CreateBucketRequest.builder().bucket(bucket).build());
            log.info("已创建 SeaweedFS 存储桶：{}", bucket);
        } catch (BucketAlreadyOwnedByYouException ignored) {
            // 并发初始化时可能已经创建
        } catch (S3Exception e) {
            throw storageError("创建存储桶", e);
        }
    }

    /** 小文件上传入口，不附加进度回调。 */
    private void putObject(String relativePath, Path source, String contentType) {
        putObject(relativePath, source, contentType, null);
    }

    /**
     * 将本地文件上传到 S3。
     *
     * <p>onProgress 非空时，先立即触发一次心跳，随后用 ContentStreamProvider 每 30 秒按真实读取量
     * 触发心跳；Provider 每次重试都能重新打开输入流，保留 SDK 对临时网络错误的重试能力。</p>
     */
    private void putObject(
            String relativePath,
            Path source,
            String contentType,
            Runnable onProgress
    ) {
        PutObjectRequest.Builder request = PutObjectRequest.builder()
                .bucket(bucket)
                .key(normalizeKey(relativePath));
        if (StringUtils.hasText(contentType)) {
            request.contentType(contentType);
        }
        if (onProgress == null) {
            s3.putObject(request.build(), RequestBody.fromFile(source));
            return;
        }
        long contentLength;
        try {
            onProgress.run();
            contentLength = Files.size(source);
        } catch (IOException exception) {
            throw new RuntimeException("读取待上传合并文件失败", exception);
        }
        ContentStreamProvider streamProvider = () -> {
            try {
                return new ProgressInputStream(Files.newInputStream(source), onProgress);
            } catch (IOException exception) {
                throw new UncheckedIOException(exception);
            }
        };
        // ContentStreamProvider 可重新打开文件，保留 SDK 对临时的网络错误进行重试的能力。
        String bodyContentType = StringUtils.hasText(contentType)
                ? contentType
                : "application/octet-stream";
        s3.putObject(
                request.build(),
                RequestBody.fromContentProvider(streamProvider, contentLength, bodyContentType)
        );
    }

    /** 将已经读入内存的小型字节数组一次性上传到 S3；大文件禁止走此重载。 */
    private void putObject(String relativePath, byte[] bytes, String contentType) {
        PutObjectRequest.Builder request = PutObjectRequest.builder()
                .bucket(bucket)
                .key(normalizeKey(relativePath));
        if (StringUtils.hasText(contentType)) {
            request.contentType(contentType);
        }
        s3.putObject(request.build(), RequestBody.fromBytes(bytes));
    }

    /**
     * 规范化对象 key。
     *
     * <p>统一正斜杠并去掉开头斜杠，拒绝空 key、等于 {@code ..} 或包含 {@code ../} 的相对路径；
     * 对象 key 是服务端生成路径，此检查是防止配置或调用 bug 变成对象越界的最后保护。</p>
     */
    private String normalizeKey(String relativePath) {
        if (!StringUtils.hasText(relativePath)) {
            throw new IllegalArgumentException("存储路径不能为空");
        }
        String key = relativePath.replace('\\', '/');
        while (key.startsWith("/")) {
            key = key.substring(1);
        }
        if (key.isEmpty() || key.contains("../") || key.equals("..")) {
            throw new IllegalArgumentException("非法存储路径");
        }
        return key;
    }

    /** 返回并创建本地临时目录；所有合并临时文件都在此目录下以随机前缀创建。 */
    private Path tempDirectory() throws IOException {
        Path directory = Paths.get(tempDir).toAbsolutePath().normalize();
        Files.createDirectories(directory);
        return directory;
    }

    /** 删除本地临时文件；清理失败只记 WARN，不覆盖已经发生的上传异常。 */
    private void deleteTemp(Path temp) {
        if (temp == null) {
            return;
        }
        try {
            Files.deleteIfExists(temp);
        } catch (IOException e) {
            log.warn("删除 SeaweedFS 临时文件失败：{}", temp, e);
        }
    }

    /** 统一包装 S3 错误，避免上层直接依赖 AWS SDK 异常类型。 */
    private RuntimeException storageError(String action, S3Exception e) {
        log.error("SeaweedFS {}失败：status={}，message={}", action, e.statusCode(), e.getMessage());
        return new RuntimeException("SeaweedFS " + action + "失败：" + e.getMessage(), e);
    }

    /**
     * 合并输出流的延迟上传包装器。
     *
     * <p>写阶段只写临时文件，close 是唯一触发远程上传的提交点。close 需可重复调用且幂等；
     * 无论上传成功失败都清理本地临时文件，防止临时目录无限增长。</p>
     */
    private final class UploadOnCloseOutputStream extends FilterOutputStream {

        private final Path temp;
        private final String key;
        private final Runnable onProgress;
        private boolean closed;

        /**
         * 保存本地临时文件路径与目标 key；构造阶段不访问远程对象存储。
         *
         * @param out MultipartFile/临时文件输出流
         * @param temp 本次合并生成的临时文件
         * @param key 规范化后的对象 key
         * @param onProgress 可为空的实际上传进度回调
         */
        private UploadOnCloseOutputStream(
                OutputStream out,
                Path temp,
                String key,
                Runnable onProgress
        ) {
            super(out);
            this.temp = temp;
            this.key = key;
            this.onProgress = onProgress;
        }

        @Override
        public void write(byte[] b, int off, int len) throws IOException {
            out.write(b, off, len);
        }

        @Override
        public void close() throws IOException {
            // 防止 try-with-resources 和显式 close 双重执行导致同一对象重复 putObject。
            if (closed) {
                return;
            }
            closed = true;
            try {
                out.close();
                putObject(key, temp, null, onProgress);
            } catch (IOException | RuntimeException e) {
                throw new IOException("上传合并文件到 SeaweedFS 失败", e);
            } finally {
                // 临时文件绝不能成为长期状态；远程上传成败都不应留在本地。
                deleteTemp(temp);
            }
        }
    }
}
