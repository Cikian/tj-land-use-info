package org.jeecg.modules.land.archive.dto;

import lombok.Data;
import lombok.experimental.Accessors;

import java.io.Serializable;

/**
 * @Description: 档案类别「迁移并移除 / 合并」入参
 * @Author: 星际空间（天津）科技发展有限公司
 * @Date: 2026-12-01
 * @Version: V1.0
 *
 * <p>语义（与 {@code IArchiveCategoryService#deleteWithMigrate} 对应）：
 * 把 {@code id} 这棵子树下的<b>全部卷内文件</b>改挂到 {@code targetCategoryId}，
 * 然后把整棵子树逻辑删除。{@code targetCategoryId} 为空时要求子树内没有任何文件。
 */
@Data
@Accessors(chain = true)
public class ArchiveCategoryMigrateDTO implements Serializable {

    private static final long serialVersionUID = 1L;

    /** 要移除 / 被合并掉的类别ID（整棵子树一起处理） */
    private String id;

    /**
     * 文件迁往的类别ID。
     *
     * <p>必须是一个<b>启用状态的叶子类别</b>，且不能位于 {@link #id} 这棵子树内
     * （否则「迁过去马上又被删掉」）。
     */
    private String targetCategoryId;
}
