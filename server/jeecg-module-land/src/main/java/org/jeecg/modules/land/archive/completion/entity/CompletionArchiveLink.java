package org.jeecg.modules.land.archive.completion.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.fasterxml.jackson.annotation.JsonFormat;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.experimental.Accessors;
import org.springframework.format.annotation.DateTimeFormat;

import java.io.Serializable;
import java.util.Date;

/**
 * @Description: 竣工验收历史档案-扫描件关联（1:N）
 * @Author: 星际空间（天津）科技发展有限公司
 * @Date: 2026-11-30
 * @Version V1.0
 *
 * <p>表 {@code t_completion_archive_link}，建表脚本
 * {@code sql/completion/06_completion_archive_link.sql}。
 *
 * <p><b>★ 为什么从「单指针」改成关联表</b>：清单 §6.2.7 只给了
 * {@code t_completion_archive.archive_id} 一列，是单值指针 —— 关联第二份扫描件
 * 就会覆盖第一份。而一个竣工验收历史项目的工程资料本来就分多卷
 * （施工 / 监理 / 竣工图 …），用户反馈「一个项目涉及多个档案，但只能关联一个」。
 * 因此关联关系下沉到本表（1:N），{@code t_completion_archive.archive_id} 保留为
 * 「主扫描件」指针以兼容既有筛选与导出。
 *
 * <p><b>★ 没有 del_flag</b>：关联是一条「边」，取消关联就物理删除这一行；
 * 历史档案本身仍走软删。{@code t_archive} 被软删时本行保留（档案恢复后关联自动生效），
 * 但查询与计数都会 JOIN 掉 {@code del_flag = 1} 的档案。
 */
@Data
@Accessors(chain = true)
@EqualsAndHashCode(callSuper = false)
@TableName("t_completion_archive_link")
public class CompletionArchiveLink implements Serializable {

    private static final long serialVersionUID = 1L;

    /** 主键 */
    @TableId(type = IdType.ASSIGN_ID)
    private String id;

    /** 历史档案ID → t_completion_archive.id */
    private String completionId;

    /** 扫描件档案ID → t_archive.id（扫描件本体在 t_archive_file） */
    private String archiveId;

    /** 是否主扫描件：一份历史档案只应有一个（1 是 / 0 否） */
    private Integer isPrimary;

    /** 展示排序（同分按创建时间） */
    private Integer sortNo;

    /** 关联人 */
    private String createBy;

    /** 关联时间 */
    @JsonFormat(timezone = "GMT+8", pattern = "yyyy-MM-dd HH:mm:ss")
    @DateTimeFormat(pattern = "yyyy-MM-dd HH:mm:ss")
    private Date createTime;
}
