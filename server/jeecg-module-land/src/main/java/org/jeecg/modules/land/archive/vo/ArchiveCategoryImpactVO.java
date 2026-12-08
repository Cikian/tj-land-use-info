package org.jeecg.modules.land.archive.vo;

import lombok.Data;
import lombok.experimental.Accessors;

import java.io.Serializable;

/**
 * @Description: 档案类别影响范围（「移除 / 合并」弹窗的确认文案数据）
 * @Author: 星际空间（天津）科技发展有限公司
 * @Date: 2026-12-01
 * @Version: V1.0
 *
 * <p>给用户点「移除」之前看清楚「会删掉什么、要迁走多少文件」，
 * 数字全部现算，不用列表里的 archiveCount（那是含子树的文件数，且可能已过期）。
 */
@Data
@Accessors(chain = true)
public class ArchiveCategoryImpactVO implements Serializable {

    private static final long serialVersionUID = 1L;

    /** 类别ID */
    private String categoryId;

    /** 类别名称 */
    private String categoryName;

    /** 全路径名称，如「基本建设手续 / 施工许可」 */
    private String fullPathName;

    /** 直接子类别数 */
    private long childCategoryCount;

    /** 整棵子树的类别数（不含自身），删除时会一起移除 */
    private long descendantCategoryCount;

    /** 整棵子树下的卷内文件数（不为 0 时必须选迁移目标） */
    private long fileCount;

    /** 这些文件分布在几个案卷上（只影响操作记录条数） */
    private long archiveCount;
}
