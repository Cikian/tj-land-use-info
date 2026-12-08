package org.jeecg.modules.land.archive.completion.service;

import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.service.IService;
import org.jeecg.modules.land.archive.completion.dto.CompletionQueryDTO;
import org.jeecg.modules.land.archive.completion.dto.CompletionSaveDTO;
import org.jeecg.modules.land.archive.completion.entity.CompletionArchive;
import org.jeecg.modules.land.archive.completion.vo.CompletionBatchLinkResultVO;
import org.jeecg.modules.land.archive.completion.vo.CompletionStatVO;
import org.jeecg.modules.land.archive.completion.vo.RelatedArchiveVO;

import java.util.List;

/**
 * @Description: 竣工验收项目历史工程资料数字化档案 Service
 * @Author: 星际空间（天津）科技发展有限公司
 * @Date: 2026-09-30
 * @Version: V1.0
 *
 * <p>职责边界：
 * <ol>
 *   <li><b>档案本身</b>：增删改查、数字化状态变更、档案编号（JG-{yyyy}-{4位}）；</li>
 *   <li><b>数字化追踪</b>：状态白名单校验 + 进度折算（清单 §6.3.8 的重点）；</li>
 *   <li><b>扫描件关联</b>：关联关系落 {@code t_completion_archive_link}（<b>1:N</b>），
 *       主扫描件指针与份数写在自己表的 {@code archive_id} / {@code archive_count}，
 *       <b>不写</b> {@code t_archive}（扫描件的生命周期完全归档案管理模块）；</li>
 *   <li><b>查询与统计</b>：列表 / 状态计数 / 6 组统计共用同一套条件。</li>
 * </ol>
 */
public interface ICompletionArchiveService extends IService<CompletionArchive> {

    // ==================================================================
    // 查询
    // ==================================================================

    /** 档案分页（档案页 / 查询共用；含序号与数字化进度的非表字段） */
    IPage<CompletionArchive> queryPage(CompletionQueryDTO query);

    /** 档案详情（含数字化进度 + 关联扫描件列表） */
    CompletionArchive queryDetail(String id);

    /** 导出取数：不分页（序号从 1 连续编） */
    List<CompletionArchive> queryForExport(CompletionQueryDTO query);

    /** 汇总与 6 组分类统计（一次请求全部返回） */
    CompletionStatVO queryStat(CompletionQueryDTO query);

    /** 各数字化状态计数（固定 3 项，数量为 0 也返回，前端 tab 角标直接用） */
    List<CompletionStatVO.StatusCount> countByStatus(CompletionQueryDTO query);

    // ==================================================================
    // 增删改
    // ==================================================================

    /** 新增历史档案（编号自动生成或手工指定，返回新 id） */
    String createArchive(CompletionSaveDTO dto);

    /** 编辑档案（逐字段覆盖，允许把已填字段清空为 NULL） */
    void updateArchive(CompletionSaveDTO dto);

    /** ★变更数字化状态（只改 digitize_status 一列，不做流转顺序校验） */
    void changeDigitizeStatus(String id, String digitizeStatus);

    /** 删除（逻辑删除；不动档案、不动配套项目） */
    void deleteArchive(String id);

    /** 批量删除 */
    void deleteArchives(List<String> ids);

    // ==================================================================
    // 档案编号
    // ==================================================================

    /** 预生成档案编号 JG-{yyyy}-{4位}（仅预览，不落库） */
    String generateArchiveNo(Integer year);

    /** 档案编号唯一校验（编辑时排除自身） */
    void checkArchiveNoUnique(String archiveNo, String excludeId);

    // ==================================================================
    // 关联扫描件（1:N；只读 t_archive，关联关系落 t_completion_archive_link）
    // ==================================================================

    /**
     * 某条历史档案<b>已关联</b>的扫描件（主扫描件在最前）。
     *
     * <p>与 {@link #queryRelatedArchives} 的区别：本方法答「实际挂了哪几份」，
     * 那个答「本项目下有哪些可以挂」（候选，挑档案用）。
     */
    List<RelatedArchiveVO> queryLinkedArchives(String id);

    /** 某条档案对应的全部扫描件（配套项目ID 优先，宗地编号兜底） */
    List<RelatedArchiveVO> queryRelatedArchives(String id, Integer limit);

    /** 挑档案列表（按配套项目/宗地过滤，或按关键词全局搜） */
    List<RelatedArchiveVO> queryArchivesForPick(String facilityId, String crzdbh, String keyword, Integer limit);

    /**
     * 追加关联一份扫描件档案（幂等：已挂过则不重复挂）。
     *
     * <p>首次关联自动成为「主扫描件」（写入 {@code archive_id}）；之后的追加不影响主扫描件。
     */
    void linkArchive(String id, String archiveId);

    /**
     * 追加关联多份扫描件（一次事务，先整体校验再写）。
     *
     * @return 实际新增的份数（已挂过的跳过）
     */
    int linkArchiveList(String id, List<String> archiveIds);

    /**
     * 取消其中一份关联。
     *
     * <p>取消的若是主扫描件，自动把剩余的第一份提升为主扫描件 ——
     * 否则一条明明还挂着 3 份的档案会在列表里显示「未挂扫描件」。
     */
    void removeArchiveLink(String id, String archiveId);

    /** 设为主扫描件（先全清标记再标一个，幂等） */
    void setPrimaryArchive(String id, String archiveId);

    /**
     * 多条历史档案批量关联到同一个扫描件档案。
     *
     * <p>整批一个事务：任一 ID 无效或写入失败均整批回滚，不产生部分成功；
     * 每条按自己的关联表重算主扫描件与份数。
     */
    CompletionBatchLinkResultVO linkArchives(List<String> ids, String archiveId);

    /** 取消全部关联（archive_id 置空 + archive_count 归零） */
    void unlinkArchive(String id);
}
