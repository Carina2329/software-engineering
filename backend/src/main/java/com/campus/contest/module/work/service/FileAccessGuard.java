package com.campus.contest.module.work.service;

import com.campus.contest.module.work.entity.FileDO;

/**
 * 文件资源归属检查接口（EP-050 / EP-051，RBAC 数据范围在文件域的落地）。
 *
 * <p><b>【结构注释】</b></p>
 * <ul>
 *   <li>所属层次：RBAC 数据范围控制 → work 模块文件访问接口，实现类为 {@code FileAccessGuardImpl}。</li>
 *   <li>调用方：FileServiceImpl 等下载/读取文件的服务，在返回文件内容前调用。</li>
 *   <li>职责边界：功能权限（有没有 file:download 权限）由 @PreAuthorize 负责；
 *       本接口只负责水平越权判断（能不能看“这一份”文件）。</li>
 * </ul>
 *
 * <p><b>【功能实现说明】</b></p>
 * <ul>
 *   <li>非上传人且非管理员访问他人文件时，按「资源不存在或对当前用户不可见」返回 404，
 *       避免通过状态码探测他人文件是否存在；</li>
 *   <li>返回值为本次下载应使用的文件名：普通合法访问保持原名，盲评评委只能得到匿名下载名。</li>
 * </ul>
 */
public interface FileAccessGuard {

    /**
     * 校验当前用户是否可以访问该文件，并返回本次下载应使用的文件名。
     *
     * <p>盲评评委只能获得匿名下载名；其他合法访问保持原始文件名。
     * 不可访问时抛 BizException(40404)，未认证时抛 401。</p>
     *
     * @param file 待访问的文件实体
     * @return 本次下载响应应使用的文件名
     */
    String requireDownloadable(FileDO file);
}