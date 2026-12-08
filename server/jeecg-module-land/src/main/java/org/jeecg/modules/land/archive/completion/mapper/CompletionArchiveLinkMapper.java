package org.jeecg.modules.land.archive.completion.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;
import org.jeecg.modules.land.archive.completion.entity.CompletionArchiveLink;

/**
 * @Description: 竣工验收历史档案-扫描件关联 Mapper（1:N）
 * @Author: 星际空间（天津）科技发展有限公司
 * @Date: 2026-11-30
 * @Version V1.0
 *
 * <p>只有「维护关联边」的几条语句，因此<b>用注解 SQL 而不是 XML</b>
 * （与 {@code DataRecycleMapper} 同一取舍：语句短、无动态条件，单独开一个 XML 反而分散）。
 * 「已关联的扫描件列表」需要 JOIN {@code t_archive} 并映射 20 列，
 * 放在 {@code CompletionArchiveMapper.xml} 的 {@code selectLinkedArchives} 里。
 *
 * <p>★ 本表<b>没有 del_flag</b>：取消关联 = 物理删除这一行。
 * 所有「有效关联」的判定都要 JOIN 掉 {@code t_archive.del_flag = 1}（档案被软删时不算一份），
 * 但行本身保留 —— 档案恢复后关联自动重新生效。
 */
public interface CompletionArchiveLinkMapper extends BaseMapper<CompletionArchiveLink> {

    /** 该历史档案的「有效」关联份数（JOIN t_archive 且未删除）—— archive_count 的唯一口径 */
    @Select("SELECT COUNT(1) FROM `t_completion_archive_link` l"
            + " JOIN `t_archive` a ON a.`id` = l.`archive_id` AND a.`del_flag` = 0"
            + " WHERE l.`completion_id` = #{completionId}")
    int countValidLinks(@Param("completionId") String completionId);

    /**
     * 清掉该历史档案的全部「主扫描件」标记。
     *
     * <p>★ 为什么用「先全清、再标一个」而不是「只标新的、清旧的」：
     * 并发或历史脏数据下可能出现多个 is_primary = 1，只清旧的就永远收不干净；
     * 全清再标一个是幂等的，跑多少次结果都一样。
     */
    @Update("UPDATE `t_completion_archive_link` SET `is_primary` = 0"
            + " WHERE `completion_id` = #{completionId}")
    int clearPrimary(@Param("completionId") String completionId);

    /** 把某条关联标为主扫描件 */
    @Update("UPDATE `t_completion_archive_link` SET `is_primary` = 1 WHERE `id` = #{linkId}")
    int markPrimary(@Param("linkId") String linkId);

    /** 取消「这一份」关联（物理删除这一行；不存在时返回 0） */
    @Delete("DELETE FROM `t_completion_archive_link`"
            + " WHERE `completion_id` = #{completionId} AND `archive_id` = #{archiveId}")
    int deletePair(@Param("completionId") String completionId,
                   @Param("archiveId") String archiveId);

    /** 取消「全部」关联（一条历史档案改挂到别的项目时用） */
    @Delete("DELETE FROM `t_completion_archive_link` WHERE `completion_id` = #{completionId}")
    int deleteByCompletion(@Param("completionId") String completionId);
}
