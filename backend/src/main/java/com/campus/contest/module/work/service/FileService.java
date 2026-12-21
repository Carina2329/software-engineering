package com.campus.contest.module.work.service;

import com.baomidou.mybatisplus.extension.service.IService;
import com.campus.contest.module.work.dto.FileUploadResult;
import com.campus.contest.module.work.entity.FileDO;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;

public interface FileService extends IService<FileDO> {

    /**
     * 小文件批量上传。
     *
     * <p>每个文件独立计算 SHA-256、写入存储并开启自己的数据库事务；单文件失败只返回该文件的
     * failure 结果，不影响批次中的其他文件。相同内容优先复用本人文件，本人软删除文件会条件恢复，
     * 他人同内容文件按冲突处理，不允许跨用户秒传泄露。</p>
     */
    List<FileUploadResult> batchUpload(List<MultipartFile> files, String purpose);

    /**
     * 删除未被作品版本引用的本人文件。
     *
     * <p>先检查 work_file 引用计数，再以 deleted=0/version 条件做逻辑删除；只有数据库条件更新
     * 成功后才删除物理对象。管理员/ALL 范围可执行维护性清理，删除失败返回受控错误。</p>
     */
    void deleteUnreferenced(Long fileId);
}
