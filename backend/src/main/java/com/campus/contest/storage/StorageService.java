package com.campus.contest.storage;

import org.springframework.core.io.Resource;
import org.springframework.web.multipart.MultipartFile;

import java.io.InputStream;
import java.io.OutputStream;

/**
 * 文件存储的统一抽象。
 *
 * <p>业务层只依赖本接口，不感知文件位于本地磁盘还是 SeaweedFS/S3。不同实现必须遵守以下契约：</p>
 * <ul>
 *   <li>{@code relativePath} 永远由服务端生成，不能直接拼接用户原始文件名；</li>
 *   <li>{@link #type()} 返回稳定的存储类型编号，与 file.storage_type 一起参与秒传去重；</li>
 *   <li>{@link #store} 保存小文件并返回相对路径；</li>
 *   <li>{@link #write}、{@link #open}、{@link #create} 用于分片和合并的流式 I/O；</li>
 *   <li>删除不存在的对象应保持幂等，避免失败清理再次覆盖原始业务异常。</li>
 * </ul>
 *
 * <p>{@code create(relativePath, onProgress)} 的 onProgress 只能在真实读取/发送数据时触发，
 * 不能由独立定时线程无条件续租，否则对象存储卡死时会被误判为仍有进展。</p>
 */
public interface StorageService {

    /** 文件存储类型：1 本地磁盘，2 对象存储（SeaweedFS）。 */
    int type();

    /**
     * 保存一个已通过基础检查的 MultipartFile。
     *
     * <p>返回路径必须是相对存储根的安全 key，不能包含原始文件名、控制字符或 {@code ..}。</p>
     */
    String store(MultipartFile file);

    /** 读取文件资源；对象不存在时返回 null，其他存储错误由实现抛出受控异常。 */
    Resource load(String relativePath);

    /** 删除指定相对路径的对象；不存在时应幂等成功。 */
    void delete(String relativePath);

    /** 把输入流复制到指定相对路径；用于写入一个新的唯一分片对象。 */
    void write(String relativePath, InputStream in);

    /** 打开指定对象的输入流；合并分片和范围下载使用，调用方负责 close。 */
    InputStream open(String relativePath);

    /**
     * 创建指定路径的输出流。
     *
     * <p>调用方写完后必须 close；close 才可能真正提交到对象存储。发现写失败时应删除此路径，
     * 不得留下半成品被最终事务引用。</p>
     */
    OutputStream create(String relativePath);

    /**
     * 创建带进展观察的输出流。
     *
     * <p>对象存储可能在 close() 时才真正上传，此时只有数据被实际读取/发送才应调用
     * onProgress；不能使用独立定时线程无条件续租。默认实现忽略回调，适合不直接提供
     * 字节级进展观察的存储，但 SeaweedStorage 会在本地临时文件上传阶段包装输入流调用回调。</p>
     */
    default OutputStream create(String relativePath, Runnable onProgress) {
        return create(relativePath);
    }
}
