package org.jeecg.modules.land.archive.completion.vo;

import com.fasterxml.jackson.annotation.JsonFormat;
import lombok.Data;
import org.springframework.format.annotation.DateTimeFormat;

import java.io.Serializable;
import java.util.Date;

/**
 * @Description: 竣工验收项目历史工程资料数字化档案-关联扫描件行（只读，来源 t_archive）
 * @Author: 星际空间（天津）科技发展有限公司
 * @Date: 2026-09-30
 * @Version V1.0
 *
 * <p><b>★ 扫描件口径（清单 §6.3.8 + 需求方确认）</b>：历史工程资料的扫描件
 * <b>不另建附件表</b>，统一挂在档案管理模块的 {@code t_archive / t_archive_file} 下；
 * 本模块用关联表 {@code t_completion_archive_link} 记 <b>1:N</b> 关联
 * （一条历史档案可挂多份扫描件档案），{@code t_completion_archive.archive_id}
 * 保留为「主扫描件」指针。页面上：
 * <ul>
 *   <li>「已关联扫描件」= 关联表 JOIN {@code t_archive}（本 VO 带 {@code linkId} / {@code isPrimary}）；</li>
 *   <li>「本项目相关归档」/「挑档案」= 按配套项目ID 优先、出让宗地编号兜底反查的候选，
 *       不读关联表，因此 {@code linkId} / {@code isPrimary} 为 null。</li>
 * </ul>
 *
 * <p>这样做的好处：档案模块已经实现了上传、预览、下载、类别树、ZIP 导出、操作日志，
 * 本模块再建一套附件表就意味着两套权限、两套存储路径、两套清理逻辑。
 *
 * <p><b>★ 为什么不在本模块复用台账模块的 {@code archive.ledger.vo.RelatedArchiveVO}</b>：
 * 两个模块是彼此独立的交付物（各自的脚本、菜单、权限、测试），
 * 跨模块 import 会让「改台账的 VO 影响历史档案」成为可能。
 * 这 20 个字段是只读投影，重复一份换来模块间零耦合，是划算的。
 */
@Data
public class RelatedArchiveVO implements Serializable {

    private static final long serialVersionUID = 1L;

    /** 档案ID（t_archive.id） */
    private String id;

    /** 档案号（DA-{yyyy}-{4位}） */
    private String archiveNo;

    /** 档案名称 / 案卷题名 */
    private String archiveName;

    /** 档案形态：electronic 电子档案 / paper 纸质档案 */
    private String archiveType;

    /** 密级 */
    private String secretLevel;

    /** 保管期限 */
    private String retention;

    /** 档案年度 */
    private Integer archiveYear;

    /** 归档日期 */
    @JsonFormat(timezone = "GMT+8", pattern = "yyyy-MM-dd")
    @DateTimeFormat(pattern = "yyyy-MM-dd")
    private Date archiveDate;

    /** 状态：未归档/归档中/审核中/已归档 */
    private String status;

    /** 所属行政区 */
    private String xzqh;

    /** 责任部门 */
    private String responsibleDept;

    /** 关联配套项目ID */
    private String facilityId;

    /** 配套项目名称（冗余） */
    private String ptxmmc;

    /** 出让宗地编号（冗余） */
    private String crzdbh;

    /** 地块名称（冗余） */
    private String dkmc;

    /** 配套设施类别（冗余） */
    private String ptsslb;

    /** 文件数（冗余） */
    private Integer fileCount;

    /** 文件总字节（冗余） */
    private Long totalSize;

    /** 备注 */
    private String remark;

    /** 创建时间 */
    @JsonFormat(timezone = "GMT+8", pattern = "yyyy-MM-dd HH:mm:ss")
    @DateTimeFormat(pattern = "yyyy-MM-dd HH:mm:ss")
    private Date createTime;

    // ------------------------------------------------------------------
    // 关联关系字段（只有「已关联扫描件」列表才有值，候选列表为 null）
    // ------------------------------------------------------------------

    /**
     * 关联记录ID（{@code t_completion_archive_link.id}）。
     *
     * <p>取消关联 / 设为主扫描件都按它定位；候选列表（挑档案）里为 null。
     */
    private String linkId;

    /** 是否主扫描件（1 是 / 0 否）。主扫描件同时写进 {@code t_completion_archive.archive_id} */
    private Integer isPrimary;
}
