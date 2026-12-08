package org.jeecg.modules.land.archive.completion.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang.StringUtils;
import org.jeecg.common.exception.JeecgBootException;
import org.jeecg.modules.land.archive.completion.dto.CompletionQueryDTO;
import org.jeecg.modules.land.archive.completion.dto.CompletionSaveDTO;
import org.jeecg.modules.land.archive.completion.entity.CompletionArchive;
import org.jeecg.modules.land.archive.completion.entity.CompletionArchiveLink;
import org.jeecg.modules.land.archive.completion.enums.DigitizeStatus;
import org.jeecg.modules.land.archive.completion.mapper.CompletionArchiveLinkMapper;
import org.jeecg.modules.land.archive.completion.mapper.CompletionArchiveMapper;
import org.jeecg.modules.land.archive.completion.service.ICompletionArchiveService;
import org.jeecg.modules.land.archive.completion.support.CompletionSupport;
import org.jeecg.modules.land.archive.completion.vo.CompletionBatchLinkResultVO;
import org.jeecg.modules.land.archive.completion.vo.CompletionStatVO;
import org.jeecg.modules.land.archive.completion.vo.RelatedArchiveVO;
import org.springframework.beans.BeanUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.Map;

/**
 * @Description: 竣工验收项目历史工程资料数字化档案 Service 实现（方案 2.3.2 第 8 项）
 * @Author: 星际空间（天津）科技发展有限公司
 * @Date: 2026-09-30
 * @Version: V1.0
 *
 * <p>本类是模块的业务总闸，负责四件事：
 * <ol>
 *   <li><b>档案增删改</b>：档案编号（自动/手工）、数字化状态校验、进度折算；</li>
 *   <li><b>查询与统计</b>：列表 / 状态计数 / 6 组统计共用同一套条件（SQL 侧同一段 queryWhere）；</li>
 *   <li><b>扫描件关联</b>：关联关系落在 {@code t_completion_archive_link}（<b>1:N</b>，
 *       一条历史档案可挂多份扫描件档案），主扫描件指针与份数写在
 *       {@code t_completion_archive.archive_id / archive_count}；
 *       <b>不写</b> {@code t_archive}（扫描件生命周期归档案模块）；</li>
 *   <li><b>历史项目可空关联</b>：{@code land_id} / {@code facility_id} / {@code crzdbh}
 *       允许为空——存量历史项目不一定有对应的宗地/配套项目记录（清单 §6.3.8）。</li>
 * </ol>
 *
 * <p><b>★ 无状态机</b>：历史资料的数字化是线下加工，完成后回系统登记，
 * {@code digitizeStatus} 由前端传入，这里只校验「值在 3 个合法取值内」，
 * 不做「未数字化 → 数字化中 → 已数字化」的顺序判定
 * （业务上完全可能一次性把一批资料整体标成已数字化）。
 *
 * <p><b>★ 项目类型 / 保管期限为什么不在后端硬校验取值</b>：
 * 这两列是字典驱动（{@code land_completion_project_type} / {@code land_completion_retention}），
 * 中心随时可能在数据字典里加取值。若后端写死一份常量，就会出现
 * 「字典里加了新类型、页面能选、保存却被后端拒绝」的故障。
 * 它们只驱动下拉与统计分组，不驱动任何逻辑，因此<b>只由前端按字典限制输入，后端不做白名单</b>；
 * 而 {@code digitizeStatus} 是代码枚举、且驱动配色与统计口径，必须后端把关。
 * —— 与第 7 项台账模块的口径完全一致。
 */
@Slf4j
@Service
public class CompletionArchiveServiceImpl
        extends ServiceImpl<CompletionArchiveMapper, CompletionArchive>
        implements ICompletionArchiveService {

    /** 档案编号前缀，完整格式 JG-{yyyy}-{4位流水}（JG = 竣工） */
    private static final String ARCHIVE_NO_PREFIX = "JG-";

    /** 档案编号生成的最大重试次数（并发下唯一键冲突时重试） */
    private static final int NO_RETRY = 3;

    /** 关联扫描件与挑档案列表的默认条数上限 */
    private static final int ARCHIVE_LIMIT_DEFAULT = 50;
    private static final int ARCHIVE_LIMIT_MAX = 200;

    /** 挑档案时给「查全部」的通配上限（没有过滤条件时不允许无限拉） */
    private static final int ARCHIVE_PICK_DEFAULT = 30;

    /** 单次批量关联上限，避免请求体过大或长事务占用连接 */
    private static final int BATCH_LINK_MAX = 100;

    /**
     * 单条历史档案最多可关联的扫描件份数。
     *
     * <p>不是业务上限（一个项目十几卷很正常），而是防「误点全选把整个档案库挂上来」：
     * 超过这个数基本是把「挑档案」当成了批量导入，提示用户分批处理。
     */
    private static final int LINK_MAX_PER_ARCHIVE = 100;

    @Autowired
    private CompletionSupport completionSupport;

    @Autowired
    private CompletionArchiveLinkMapper linkMapper;

    // ==================================================================
    // 查询
    // ==================================================================

    @Override
    public IPage<CompletionArchive> queryPage(CompletionQueryDTO query) {
        CompletionQueryDTO condition = normalize(query);
        Page<CompletionArchive> page =
                new Page<>(condition.resolvePageNo(), condition.resolvePageSize());
        IPage<CompletionArchive> result = baseMapper.selectCompletionPage(page, condition);
        List<CompletionArchive> rows = result == null ? null : result.getRecords();
        // 序号在 Service 侧赋值：SQL 里用用户变量会被分页插件的 COUNT 优化搅乱，
        // MySQL 5.7 又没有 ROW_NUMBER()（见 Mapper XML 的说明）
        fillSeq(rows, (condition.resolvePageNo() - 1) * condition.resolvePageSize());
        fillRows(rows);
        return result;
    }

    @Override
    public CompletionArchive queryDetail(String id) {
        if (StringUtils.isBlank(id)) {
            return null;
        }
        CompletionArchive archive = getById(id);
        if (archive == null) {
            return null;
        }
        CompletionSupport.fillDigitizeStats(archive);
        // 已关联的扫描件（1:N，主扫描件在最前）；份数按「有效关联」重算，
        // 避免 archive_count 冗余列与实际关联表漂移（档案被软删时尤其容易不一致）
        List<RelatedArchiveVO> linked = baseMapper.selectLinkedArchives(archive.getId());
        archive.setLinkedArchives(linked);
        archive.setArchiveCount(linked.size());
        // 候选（挑档案用）：本项目下的档案，主扫描件优先，条数有上限
        archive.setRelatedArchives(queryRelatedArchivesByEntity(archive, ARCHIVE_LIMIT_DEFAULT));
        return archive;
    }

    @Override
    public List<CompletionArchive> queryForExport(CompletionQueryDTO query) {
        List<CompletionArchive> rows = baseMapper.selectForExport(normalize(query));
        fillSeq(rows, 0);
        fillRows(rows);
        return rows;
    }

    @Override
    public List<CompletionStatVO.StatusCount> countByStatus(CompletionQueryDTO query) {
        CompletionQueryDTO condition = normalize(query);
        // 状态条件不能参与「各状态计数」的过滤，否则切换 tab 后其它 tab 的角标会全变 0。
        // 这里清空的是本次请求的独立副本（normalize 做了拷贝），不会影响别处
        condition.setDigitizeStatus(null);
        return statusCounts(condition);
    }

    @Override
    public CompletionStatVO queryStat(CompletionQueryDTO query) {
        CompletionQueryDTO condition = normalize(query);
        CompletionStatVO stat = new CompletionStatVO();

        // 1) 6 个标量指标（一次查询）
        Map<String, Object> summary = baseMapper.selectSummary(condition);
        stat.setTotal(longOf(summary, "total"));
        stat.setArchivedCount(longOf(summary, "archivedCount"));
        stat.setDigitizedCount(longOf(summary, "digitizedCount"));
        stat.setPageTotal(longOf(summary, "pageTotal"));
        stat.setFileTotal(longOf(summary, "fileTotal"));
        stat.setInvestTotal(decimalOf(summary, "investTotal"));

        // 2) 按数字化状态（★ 用独立副本清空 status 条件；否则分布图里只剩一根柱子）
        CompletionQueryDTO byStatusCondition = normalize(query);
        byStatusCondition.setDigitizeStatus(null);
        List<CompletionStatVO.StatusCount> byStatus = statusCounts(byStatusCondition);
        List<CompletionStatVO.NameCount> statusChart = new ArrayList<>(byStatus.size());
        for (CompletionStatVO.StatusCount item : byStatus) {
            statusChart.add(new CompletionStatVO.NameCount(item.getStatus(), item.getCount()));
        }
        stat.setByStatus(statusChart);

        // 3) 分组统计（列名全部是代码里的常量，不接受请求参数）
        stat.setByXzqh(baseMapper.selectStatByColumn(condition, "xzqh", "未填写"));
        stat.setByType(baseMapper.selectStatByColumn(condition, "project_type", "未填写"));
        stat.setByRetention(baseMapper.selectStatByColumn(condition, "retention", "未填写"));
        stat.setByYear(baseMapper.selectStatByYear(condition));
        stat.setByCompleteYear(baseMapper.selectStatByCompleteYear(condition));
        return stat;
    }

    // ==================================================================
    // 新增
    // ==================================================================

    @Override
    @Transactional(rollbackFor = Exception.class)
    public String createArchive(CompletionSaveDTO dto) {
        if (dto == null) {
            throw new JeecgBootException("缺少档案数据");
        }
        checkRequired(dto);
        checkDigitizeStatus(dto.getDigitizeStatus());

        CompletionArchive archive = new CompletionArchive();
        applyDto(archive, dto);
        if (StringUtils.isBlank(archive.getDigitizeStatus())) {
            archive.setDigitizeStatus(DigitizeStatus.defaultValue());
        }
        archive.setId(IdWorker.getIdStr());
        archive.setDelFlag(0);
        archive.setCreateBy(completionSupport.currentUsername());
        archive.setCreateTime(new Date());
        CompletionSupport.fillDigitizeStats(archive);
        // 新建时还没有任何关联：份数从 0 起，之后由 syncArchivePointer 维护
        // （★ 改造前这里写的是「同配套项目下的候选档案数」，与界面「扫描件 N 份」不符）
        archive.setArchiveCount(0);

        // 档案编号：手工填了就校验唯一；没填就自动生成（并发冲突时重试）
        JeecgBootException lastError = null;
        for (int attempt = 0; attempt < NO_RETRY; attempt++) {
            String archiveNo = StringUtils.isNotBlank(dto.getArchiveNo())
                    ? dto.getArchiveNo().trim()
                    : nextArchiveNo(resolveYear(archive));
            checkArchiveNoUnique(archiveNo, null);
            archive.setArchiveNo(archiveNo);
            if (save(archive)) {
                lastError = null;
                break;
            }
            lastError = new JeecgBootException("档案保存失败，请重试");
        }
        if (lastError != null) {
            throw lastError;
        }
        log.info(String.format("新增竣工验收历史档案成功：id=%s, archiveNo=%s, 项目=%s, 数字化状态=%s, 操作人=%s",
                archive.getId(), archive.getArchiveNo(), archive.getProjectName(),
                archive.getDigitizeStatus(), archive.getCreateBy()));
        return archive.getId();
    }

    // ==================================================================
    // 编辑
    // ==================================================================

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void updateArchive(CompletionSaveDTO dto) {
        if (dto == null || StringUtils.isBlank(dto.getId())) {
            throw new JeecgBootException("缺少档案ID");
        }
        CompletionArchive old = getById(dto.getId());
        if (old == null) {
            throw new JeecgBootException("档案不存在或已被删除");
        }
        if (StringUtils.isBlank(dto.getProjectName())) {
            throw new JeecgBootException("历史项目名称不能为空");
        }
        checkDigitizeStatus(dto.getDigitizeStatus());
        // 档案编号允许手工改写：传了就校验唯一（排除自身），没传就沿用旧值
        if (StringUtils.isNotBlank(dto.getArchiveNo())) {
            checkArchiveNoUnique(dto.getArchiveNo(), old.getId());
        }

        CompletionArchive update = new CompletionArchive();
        update.setId(old.getId());
        applyDto(update, dto);
        update.setArchiveNo(StringUtils.isNotBlank(dto.getArchiveNo())
                ? dto.getArchiveNo().trim() : old.getArchiveNo());
        update.setDigitizeStatus(StringUtils.isNotBlank(dto.getDigitizeStatus())
                ? dto.getDigitizeStatus().trim() : old.getDigitizeStatus());
        CompletionSupport.fillDigitizeStats(update);
        // ★ 刻意不在这里算 archive_count：它是「已关联份数」，只由 syncArchivePointer 维护；
        //   updateCompletionAll 也不写这两列（见 Mapper 注释），编辑表单碰不到扫描件关联。
        update.setUpdateBy(completionSupport.currentUsername());
        update.setUpdateTime(new Date());

        // ★ 走显式 SQL 而不是 updateById：允许把已填字段（如填错的竣工日期、页数）清空为 NULL，
        //   原因见 CompletionArchiveMapper#updateCompletionAll 的注释
        int rows = baseMapper.updateCompletionAll(update);
        if (rows <= 0) {
            throw new JeecgBootException("档案更新失败（记录可能已被删除）");
        }
        log.info("编辑竣工验收历史档案成功：id={}, archiveNo={}, 数字化状态={}",
                update.getId(), update.getArchiveNo(), update.getDigitizeStatus());
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void changeDigitizeStatus(String id, String digitizeStatus) {
        if (StringUtils.isBlank(id)) {
            throw new JeecgBootException("缺少档案ID");
        }
        if (!DigitizeStatus.isValid(digitizeStatus)) {
            throw new JeecgBootException("数字化状态「" + digitizeStatus + "」不合法，允许值："
                    + String.join("/", DigitizeStatus.allValues()));
        }
        CompletionArchive old = getById(id);
        if (old == null) {
            throw new JeecgBootException("档案不存在或已被删除");
        }
        int rows = baseMapper.updateStatus(id, digitizeStatus.trim(),
                completionSupport.currentUsername(), new Date());
        if (rows <= 0) {
            throw new JeecgBootException("数字化状态变更失败（记录可能已被删除）");
        }
        log.info("历史档案数字化状态变更：id={}, {} → {}", id, old.getDigitizeStatus(), digitizeStatus.trim());
    }

    // ==================================================================
    // 删除
    // ==================================================================

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void deleteArchive(String id) {
        if (StringUtils.isBlank(id)) {
            throw new JeecgBootException("缺少档案ID");
        }
        CompletionArchive archive = getById(id);
        if (archive == null) {
            throw new JeecgBootException("档案不存在或已被删除");
        }
        // 逻辑删除：不动 t_archive（扫描件归档案模块）、不动 t_land / 配套项目
        removeById(id);
        log.info("删除竣工验收历史档案成功：id={}, archiveNo={}, 项目={}",
                id, archive.getArchiveNo(), archive.getProjectName());
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void deleteArchives(List<String> ids) {
        if (ids == null || ids.isEmpty()) {
            return;
        }
        for (String id : ids) {
            if (StringUtils.isNotBlank(id)) {
                deleteArchive(id.trim());
            }
        }
    }

    // ==================================================================
    // 档案编号
    // ==================================================================

    @Override
    public String generateArchiveNo(Integer year) {
        int targetYear = year == null || year < 1900 || year > 2999
                ? Calendar.getInstance().get(Calendar.YEAR)
                : year;
        return nextArchiveNo(targetYear);
    }

    @Override
    public void checkArchiveNoUnique(String archiveNo, String excludeId) {
        if (StringUtils.isBlank(archiveNo)) {
            throw new JeecgBootException("档案编号不能为空");
        }
        if (baseMapper.countByArchiveNo(archiveNo.trim(), excludeId) > 0) {
            throw new JeecgBootException("档案编号「" + archiveNo.trim() + "」已存在，请更换");
        }
    }

    /** 按年度流水生成下一个档案编号 */
    private String nextArchiveNo(int year) {
        String prefix = ARCHIVE_NO_PREFIX + year + "-";
        Integer max = baseMapper.selectMaxSeqOfYear(prefix);
        int next = (max == null ? 0 : max) + 1;
        return prefix + String.format("%04d", next);
    }

    // ==================================================================
    // 关联扫描件
    // ==================================================================

    @Override
    public List<RelatedArchiveVO> queryRelatedArchives(String id, Integer limit) {
        if (StringUtils.isBlank(id)) {
            return new ArrayList<>();
        }
        CompletionArchive archive = getById(id);
        if (archive == null) {
            return new ArrayList<>();
        }
        return queryRelatedArchivesByEntity(archive, resolveArchiveLimit(limit));
    }

    @Override
    public List<RelatedArchiveVO> queryArchivesForPick(String facilityId, String crzdbh,
                                                       String keyword, Integer limit) {
        int size = limit == null || limit < 1 ? ARCHIVE_PICK_DEFAULT : Math.min(limit, ARCHIVE_LIMIT_MAX);
        return baseMapper.selectArchivesForPick(trimToNull(facilityId), trimToNull(crzdbh),
                trimToNull(keyword), size);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void linkArchive(String id, String archiveId) {
        CompletionArchive archive = requireArchive(id);
        String target = requireLinkableArchive(archiveId);
        int added = appendLinks(archive, java.util.Collections.singletonList(target));
        syncArchivePointer(archive);
        log.info("历史档案关联扫描件：completionId={}, archiveNo={}, archiveId={}, 新增={}, 操作人={}",
                archive.getId(), archive.getArchiveNo(), target, added, completionSupport.currentUsername());
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public int linkArchiveList(String id, List<String> archiveIds) {
        CompletionArchive archive = requireArchive(id);
        List<String> targets = normalizeArchiveIds(archiveIds);
        if (targets.isEmpty()) {
            throw new JeecgBootException("请选择要关联的扫描件档案");
        }
        // 先整体校验（存在性 + 份数上限）再写，避免「挂了 3 份、第 4 份才报错」
        List<String> fresh = new ArrayList<>(targets.size());
        for (String target : targets) {
            requireLinkableArchive(target);
            if (!linkExists(archive.getId(), target)) {
                fresh.add(target);
            }
        }
        int existing = linkMapper.countValidLinks(archive.getId());
        if (existing + fresh.size() > LINK_MAX_PER_ARCHIVE) {
            throw new JeecgBootException("单条历史档案最多关联 " + LINK_MAX_PER_ARCHIVE
                    + " 份扫描件，当前已有 " + existing + " 份，本次新增 " + fresh.size() + " 份");
        }
        int added = appendLinks(archive, fresh);
        syncArchivePointer(archive);
        log.info("历史档案批量关联扫描件：completionId={}, archiveNo={}, 提交={} 份, 新增={} 份, 操作人={}",
                archive.getId(), archive.getArchiveNo(), targets.size(), added,
                completionSupport.currentUsername());
        return added;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void removeArchiveLink(String id, String archiveId) {
        CompletionArchive archive = requireArchive(id);
        String target = trimToNull(archiveId);
        if (target == null) {
            throw new JeecgBootException("请选择要取消关联的扫描件");
        }
        if (linkMapper.deletePair(archive.getId(), target) <= 0) {
            throw new JeecgBootException("该扫描件未关联在本档案下，无需取消");
        }
        syncArchivePointer(archive);
        log.info("历史档案取消单份扫描件关联：completionId={}, archiveNo={}, archiveId={}, 操作人={}",
                archive.getId(), archive.getArchiveNo(), target, completionSupport.currentUsername());
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void setPrimaryArchive(String id, String archiveId) {
        CompletionArchive archive = requireArchive(id);
        String target = trimToNull(archiveId);
        if (target == null) {
            throw new JeecgBootException("请选择要设为主扫描件的档案");
        }
        RelatedArchiveVO hit = null;
        for (RelatedArchiveVO item : baseMapper.selectLinkedArchives(archive.getId())) {
            if (target.equals(item.getId())) {
                hit = item;
                break;
            }
        }
        if (hit == null) {
            throw new JeecgBootException("该扫描件未关联在本档案下，无法设为主扫描件");
        }
        // 先全清再标一个（幂等）：历史脏数据里可能有多个 is_primary = 1，只清旧标新的收不干净
        linkMapper.clearPrimary(archive.getId());
        linkMapper.markPrimary(hit.getLinkId());
        syncArchivePointer(archive);
        log.info("历史档案主扫描件变更：completionId={}, archiveNo={}, 主扫描件={}, 操作人={}",
                archive.getId(), archive.getArchiveNo(), target, completionSupport.currentUsername());
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public CompletionBatchLinkResultVO linkArchives(List<String> ids, String archiveId) {
        String targetArchiveId = trimToNull(archiveId);
        if (targetArchiveId == null) {
            throw new JeecgBootException("请选择要关联的扫描件档案");
        }
        Set<String> uniqueIds = new LinkedHashSet<>();
        if (ids != null) {
            for (String id : ids) {
                String value = trimToNull(id);
                if (value != null) {
                    uniqueIds.add(value);
                }
            }
        }
        if (uniqueIds.isEmpty()) {
            throw new JeecgBootException("请选择要批量关联的历史档案");
        }
        if (uniqueIds.size() > BATCH_LINK_MAX) {
            throw new JeecgBootException("单次最多批量关联 " + BATCH_LINK_MAX + " 条历史档案");
        }
        if (baseMapper.countArchiveById(targetArchiveId) <= 0) {
            throw new JeecgBootException("档案不存在或已被删除，整批未保存");
        }

        /*
         * 先校验完整批次再开始写，常见的“其中一条已删除”不会留下前半批。
         * 真正更新时若仍遇到并发删除或 SQL 异常，则由本方法事务整体回滚；
         * 接口不返回部分成功，调用方无需猜测哪些行已经写入。
         */
        List<CompletionArchive> archives = new ArrayList<>(uniqueIds.size());
        for (String id : uniqueIds) {
            CompletionArchive archive = getById(id);
            if (archive == null) {
                throw new JeecgBootException("历史档案「" + id + "」不存在或已被删除，整批未保存");
            }
            archives.add(archive);
        }

        String operator = completionSupport.currentUsername();
        for (CompletionArchive archive : archives) {
            // 1:N 后每条只追加一份关联（已挂过则幂等跳过），主扫描件与份数由 syncArchivePointer 重算。
            appendLinks(archive, java.util.Collections.singletonList(targetArchiveId));
            syncArchivePointer(archive);
        }

        // 每条保留与单关联相同的操作人/时间及可定位日志；只有整批写完才记成功留痕。
        for (CompletionArchive archive : archives) {
            log.info("历史档案批量关联扫描件：completionId={}, archiveNo={}, archiveId={}, 操作人={}",
                    archive.getId(), archive.getArchiveNo(), targetArchiveId, operator);
        }
        log.info("历史档案批量关联完成：archiveId={}, 共 {} 条，整批提交", targetArchiveId, archives.size());
        return new CompletionBatchLinkResultVO()
                .setRequestedCount(archives.size())
                .setSuccessCount(archives.size())
                .setArchiveId(targetArchiveId);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void unlinkArchive(String id) {
        CompletionArchive archive = requireArchive(id);
        int removed = linkMapper.deleteByCompletion(archive.getId());
        syncArchivePointer(archive);
        log.info("历史档案取消全部扫描件关联：completionId={}, archiveNo={}, 取消 {} 份, 原主扫描件={}",
                archive.getId(), archive.getArchiveNo(), removed, archive.getArchiveId());
    }

    @Override
    public List<RelatedArchiveVO> queryLinkedArchives(String id) {
        if (StringUtils.isBlank(id)) {
            return new ArrayList<>();
        }
        List<RelatedArchiveVO> linked = baseMapper.selectLinkedArchives(id);
        return linked == null ? new ArrayList<>() : linked;
    }

    // ------------------------------------------------------------------
    // 关联扫描件的内部工具（1:N）
    // ------------------------------------------------------------------

    /**
     * 追加关联（幂等：已挂过的跳过）。
     *
     * <p>★ sort_no 按「已有条数 + 本次序号」递增，而不是一律写 0：
     * 同一批插入的 create_time 常常同毫秒，排序退化成按档案号，
     * 于是「用户先选的那份」未必成为主扫描件（实测踩过：选 A、B 却把 B 设成了主扫描件）。
     * 用递增 sort_no 把「先选的排在前面」变成确定行为。
     *
     * @return 实际新增的份数
     */
    private int appendLinks(CompletionArchive archive, List<String> archiveIds) {
        if (archiveIds == null || archiveIds.isEmpty()) {
            return 0;
        }
        String operator = completionSupport.currentUsername();
        Date now = new Date();
        int sortNo = countLinksOf(archive.getId());
        int added = 0;
        for (String archiveId : archiveIds) {
            if (linkExists(archive.getId(), archiveId)) {
                continue;
            }
            CompletionArchiveLink link = new CompletionArchiveLink()
                    .setId(IdWorker.getIdStr())
                    .setCompletionId(archive.getId())
                    .setArchiveId(archiveId)
                    .setIsPrimary(0)
                    .setSortNo(sortNo++)
                    .setCreateBy(operator)
                    .setCreateTime(now);
            added += linkMapper.insert(link);
        }
        return added;
    }

    /** 该历史档案现有的关联行数（含指向已软删档案的行，用于排序基数） */
    private int countLinksOf(String completionId) {
        QueryWrapper<CompletionArchiveLink> wrapper = new QueryWrapper<>();
        wrapper.eq("completion_id", completionId);
        Long count = linkMapper.selectCount(wrapper);
        return count == null ? 0 : count.intValue();
    }

    /**
     * 把「关联表 → 主扫描件指针 → 份数」三处对齐（每次增删关联后都要调一次）。
     *
     * <p>不变式（三个必须同时成立，否则列表筛选、导出、详情会各说各话）：
     * <ol>
     *   <li>有效关联（{@code t_archive} 未删除）里**恰好一个** {@code is_primary = 1}；</li>
     *   <li>{@code t_completion_archive.archive_id} = 那个主扫描件的档案ID（没有关联时为 NULL）；</li>
     *   <li>{@code t_completion_archive.archive_count} = 有效关联份数。</li>
     * </ol>
     *
     * <p>★ 为什么主扫描件丢了要「自动提升一份」而不是留空：
     * 主扫描件是列表「扫描件 = 已挂」与导出的取值来源，留空会让一条明明挂了 3 份的
     * 历史档案在列表里显示「未挂扫描件」，触发「已数字化但未挂扫描件」的假告警。
     */
    private void syncArchivePointer(CompletionArchive archive) {
        String completionId = archive.getId();
        List<RelatedArchiveVO> valid = baseMapper.selectLinkedArchives(completionId);
        String operator = completionSupport.currentUsername();
        Date now = new Date();
        if (valid == null || valid.isEmpty()) {
            linkMapper.clearPrimary(completionId);
            writePointer(completionId, null, 0, operator, now);
            return;
        }
        RelatedArchiveVO primary = null;
        int primaryCount = 0;
        for (RelatedArchiveVO item : valid) {
            if (Integer.valueOf(1).equals(item.getIsPrimary())) {
                primary = item;
                primaryCount++;
            }
        }
        if (primary == null) {
            // 主扫描件被取消（或档案被软删）→ 提升列表里的第一份
            primary = valid.get(0);
        }
        if (primaryCount != 1) {
            linkMapper.clearPrimary(completionId);
            linkMapper.markPrimary(primary.getLinkId());
        }
        writePointer(completionId, primary.getId(), valid.size(), operator, now);
    }

    /** 写主扫描件指针 + 份数（行已被并发删除时给出明确报错，不静默成功） */
    private void writePointer(String completionId, String archiveId, int archiveCount,
                              String operator, Date now) {
        int rows = baseMapper.updateArchiveLink(completionId, archiveId, archiveCount, operator, now);
        if (rows <= 0) {
            throw new JeecgBootException("关联扫描件失败（记录可能已被删除）");
        }
    }

    /** 取档案并校验存在 */
    private CompletionArchive requireArchive(String id) {
        if (StringUtils.isBlank(id)) {
            throw new JeecgBootException("缺少档案ID");
        }
        CompletionArchive archive = getById(id);
        if (archive == null) {
            throw new JeecgBootException("档案不存在或已被删除");
        }
        return archive;
    }

    /** 校验「要关联的扫描件」存在且未删除，返回去空白后的 id */
    private String requireLinkableArchive(String archiveId) {
        String target = trimToNull(archiveId);
        if (target == null) {
            throw new JeecgBootException("请选择要关联的扫描件档案");
        }
        if (baseMapper.countArchiveById(target) <= 0) {
            throw new JeecgBootException("档案不存在或已被删除，无法关联");
        }
        return target;
    }

    /** 去空、去重（保持提交顺序） */
    private List<String> normalizeArchiveIds(List<String> ids) {
        Set<String> unique = new LinkedHashSet<>();
        if (ids != null) {
            for (String id : ids) {
                String value = trimToNull(id);
                if (value != null) {
                    unique.add(value);
                }
            }
        }
        return new ArrayList<>(unique);
    }

    /** 这条历史档案是否已经挂了这份扫描件（幂等判据，靠 uk_cal_pair 兜底） */
    private boolean linkExists(String completionId, String archiveId) {
        QueryWrapper<CompletionArchiveLink> wrapper = new QueryWrapper<>();
        wrapper.eq("completion_id", completionId).eq("archive_id", archiveId);
        Long count = linkMapper.selectCount(wrapper);
        return count != null && count > 0;
    }

    // ==================================================================
    // 私有工具
    // ==================================================================

    /**
     * 条件归一化，并**返回一份独立副本**。
     *
     * <p>★ 为什么要复制（这是从第 7 项台账模块的实测 bug 里学来的）：
     * 统计接口里「按数字化状态分布」需要把 {@code digitizeStatus} 条件清掉
     * （否则切换筛选后分布图里只剩一根柱子），若直接复用请求传入的同一个 DTO，
     * 这次清空会连带把后面按行政区/项目类型/保管期限/年度的分组统计也变成
     * 「不带状态筛选」，于是指标卡、分布图与分组统计的口径就对不上了。
     * 返回副本后，各分组可以放心地各自调整条件。
     */
    private CompletionQueryDTO normalize(CompletionQueryDTO query) {
        CompletionQueryDTO condition = new CompletionQueryDTO();
        if (query != null) {
            BeanUtils.copyProperties(query, condition);
        }
        return condition;
    }

    /** 各状态计数：固定返回 3 项，数量为 0 的状态也返回（前端 tab 不必兜底） */
    private List<CompletionStatVO.StatusCount> statusCounts(CompletionQueryDTO condition) {
        Map<String, Long> counted = new LinkedHashMap<>();
        List<CompletionStatVO.StatusCount> rows = baseMapper.selectCountGroupByStatus(condition);
        if (rows != null) {
            for (CompletionStatVO.StatusCount row : rows) {
                if (row != null && StringUtils.isNotBlank(row.getStatus())) {
                    counted.put(row.getStatus().trim(), row.getCount());
                }
            }
        }
        List<CompletionStatVO.StatusCount> result = new ArrayList<>(DigitizeStatus.values().length);
        for (String status : DigitizeStatus.allValues()) {
            Long count = counted.get(status);
            result.add(new CompletionStatVO.StatusCount(status, count == null ? 0L : count));
        }
        return result;
    }

    /** 档案的关联扫描件（配套项目ID 优先，宗地编号兜底；两者都空时返回空表） */
    private List<RelatedArchiveVO> queryRelatedArchivesByEntity(CompletionArchive archive, int limit) {
        if (archive == null) {
            return new ArrayList<>();
        }
        String facilityId = trimToNull(archive.getFacilityId());
        String crzdbh = trimToNull(archive.getCrzdbh());
        String archiveId = trimToNull(archive.getArchiveId());
        if (facilityId == null && crzdbh == null && archiveId == null) {
            return new ArrayList<>();
        }
        // 跨项目指定的扫描件也必须回显（候选列表只用于挑档案，不参与份数统计）
        List<RelatedArchiveVO> archives = baseMapper.selectRelatedArchives(facilityId, crzdbh, archiveId, limit);
        return archives == null ? new ArrayList<>() : archives;
    }

    private int resolveArchiveLimit(Integer limit) {
        if (limit == null || limit < 1) {
            return ARCHIVE_LIMIT_DEFAULT;
        }
        return Math.min(limit, ARCHIVE_LIMIT_MAX);
    }

    /** 给档案行补「序号」：offset = 前面已经翻过的行数，导出时为 0 */
    private static void fillSeq(List<CompletionArchive> rows, int offset) {
        if (rows == null || rows.isEmpty()) {
            return;
        }
        int seq = offset + 1;
        for (CompletionArchive row : rows) {
            if (row == null) {
                continue;
            }
            row.setSeq(seq++);
        }
    }

    /** 列表 / 导出的每一行都补齐数字化进度的展示字段 */
    private static void fillRows(List<CompletionArchive> rows) {
        if (rows == null) {
            return;
        }
        for (CompletionArchive row : rows) {
            CompletionSupport.fillDigitizeStats(row);
        }
    }

    /**
     * 必填校验。
     *
     * <p>只强制 {@code project_name}：它是 DDL 里的 NOT NULL，缺了必然抛 SQL 异常，
     * 这里提前拦住把「数据库约束报错」变成「一句看得懂的业务提示」。
     * 其余字段（项目编号、竣工日期、页数、DPI、参建单位等）全部允许为空 ——
     * 历史档案是**逐步补录**的：先建账，再逐项补齐；强制必填会让「先登记后完善」这个
     * 最现实的工作方式根本走不通。
     */
    private void checkRequired(CompletionSaveDTO dto) {
        if (StringUtils.isBlank(dto.getProjectName())) {
            throw new JeecgBootException("历史项目名称不能为空");
        }
    }

    /** 数字化状态必须是固定 3 值之一（无状态机，只校验取值） */
    private void checkDigitizeStatus(String status) {
        String value = trimToNull(status);
        if (value == null) {
            return;
        }
        if (!DigitizeStatus.isValid(value)) {
            throw new JeecgBootException("数字化状态「" + value + "」不合法，允许值："
                    + String.join("/", DigitizeStatus.allValues()));
        }
    }

    /** DTO → 实体（新增与编辑共用） */
    private void applyDto(CompletionArchive archive, CompletionSaveDTO dto) {
        archive.setProjectName(trimToNull(dto.getProjectName()));
        archive.setProjectCode(trimToNull(dto.getProjectCode()));
        archive.setXzqh(trimToNull(dto.getXzqh()));
        archive.setProjectType(trimToNull(dto.getProjectType()));

        archive.setLandId(trimToNull(dto.getLandId()));
        archive.setFacilityId(trimToNull(dto.getFacilityId()));
        archive.setCrzdbh(trimToNull(dto.getCrzdbh()));
        archive.setPtxmmc(trimToNull(dto.getPtxmmc()));
        archive.setDkmc(trimToNull(dto.getDkmc()));
        archive.setPtsslb(trimToNull(dto.getPtsslb()));

        archive.setBuildUnit(trimToNull(dto.getBuildUnit()));
        archive.setConstructUnit(trimToNull(dto.getConstructUnit()));
        archive.setDesignUnit(trimToNull(dto.getDesignUnit()));
        archive.setSuperviseUnit(trimToNull(dto.getSuperviseUnit()));

        archive.setStartDate(dto.getStartDate());
        archive.setCompleteDate(dto.getCompleteDate());
        archive.setAcceptanceDate(dto.getAcceptanceDate());

        archive.setInvestAmount(dto.getInvestAmount());
        archive.setRetention(trimToNull(dto.getRetention()));

        archive.setDigitizeStatus(trimToNull(dto.getDigitizeStatus()));
        archive.setDigitizeDate(dto.getDigitizeDate());
        archive.setDigitizeOrg(trimToNull(dto.getDigitizeOrg()));
        archive.setPageCount(dto.getPageCount());
        archive.setFileCount(dto.getFileCount());
        archive.setScanDpi(dto.getScanDpi());

        archive.setRemark(trimToNull(dto.getRemark()));
        // ★ 注意：这里<b>不</b>处理 archive_id / archive_count / del_flag
        //   （扫描件指针与删除标记都不允许被表单改动）
    }

    /**
     * 编号年度：优先按竣工日期，其次按验收日期，最后按当前年。
     *
     * <p>理由：历史档案的「档案年度」通常就是项目竣工/验收的年度，
     * 这样同一个年度批次的项目会拿到同一前缀的连号，便于人工核对。
     */
    private int resolveYear(CompletionArchive archive) {
        Date date = archive.getCompleteDate() != null ? archive.getCompleteDate()
                : (archive.getAcceptanceDate() != null ? archive.getAcceptanceDate() : new Date());
        Calendar calendar = Calendar.getInstance();
        calendar.setTime(date);
        return calendar.get(Calendar.YEAR);
    }

    /** 从 Map 里取 long（数值列在 JDBC 下可能是 Long / BigInteger / BigDecimal） */
    private static long longOf(Map<String, Object> map, String key) {
        if (map == null || key == null) {
            return 0L;
        }
        Object value = map.get(key);
        if (value == null) {
            return 0L;
        }
        if (value instanceof Number) {
            return ((Number) value).longValue();
        }
        try {
            return Long.parseLong(String.valueOf(value));
        } catch (NumberFormatException e) {
            return 0L;
        }
    }

    /** 从 Map 里取 BigDecimal（投资额合计） */
    private static BigDecimal decimalOf(Map<String, Object> map, String key) {
        if (map == null || key == null) {
            return BigDecimal.ZERO;
        }
        Object value = map.get(key);
        if (value == null) {
            return BigDecimal.ZERO;
        }
        if (value instanceof BigDecimal) {
            return (BigDecimal) value;
        }
        if (value instanceof Number) {
            return BigDecimal.valueOf(((Number) value).doubleValue());
        }
        try {
            return new BigDecimal(String.valueOf(value));
        } catch (NumberFormatException e) {
            return BigDecimal.ZERO;
        }
    }

    private static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    /** 当前登录账号（供导出等场景复用） */
    public String currentUsername() {
        return completionSupport.currentUsername();
    }
}
