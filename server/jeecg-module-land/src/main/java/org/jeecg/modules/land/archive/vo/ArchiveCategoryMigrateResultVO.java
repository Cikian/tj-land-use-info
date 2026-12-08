package org.jeecg.modules.land.archive.vo;

import lombok.Data;
import lombok.experimental.Accessors;

import java.io.Serializable;

/**
 * @Description: 档案类别「迁移并移除 / 合并」结果
 * @Author: 星际空间（天津）科技发展有限公司
 * @Date: 2026-12-01
 * @Version: V1.0
 *
 * <p>三个计数都取自库内真实影响行数（不是入参推断），前端据此给一句可核对的回执：
 * 「已把 12 个卷内文件迁到「基本建设手续 / 施工许可」，移除类别 3 个」。
 */
@Data
@Accessors(chain = true)
public class ArchiveCategoryMigrateResultVO implements Serializable {

    private static final long serialVersionUID = 1L;

    /** 被移除的类别数（含子树） */
    private int removedCategoryCount;

    /** 实际迁移的卷内文件数 */
    private int migratedFileCount;

    /** 这些文件分布在几个案卷上（每个案卷会写一条操作记录） */
    private int affectedArchiveCount;

    /** 迁移目标类别ID（未迁移时为 null） */
    private String targetCategoryId;

    /** 迁移目标类别全路径名称（未迁移时为 null） */
    private String targetCategoryName;

    /** 被移除类别的全路径名称，便于回执与日志 */
    private String sourcePathName;
}
