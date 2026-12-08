package org.jeecg.modules.land.archive;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.jeecg.common.api.vo.Result;
import org.jeecg.common.exception.JeecgBootException;
import org.jeecg.modules.land.archive.controller.ArchiveCategoryController;
import org.jeecg.modules.land.archive.dto.ArchiveCategoryMigrateDTO;
import org.jeecg.modules.land.archive.entity.Archive;
import org.jeecg.modules.land.archive.entity.ArchiveCategory;
import org.jeecg.modules.land.archive.entity.ArchiveLog;
import org.jeecg.modules.land.archive.mapper.ArchiveCategoryMapper;
import org.jeecg.modules.land.archive.mapper.ArchiveMapper;
import org.jeecg.modules.land.archive.service.IArchiveCategoryService;
import org.jeecg.modules.land.archive.service.IArchiveLogService;
import org.jeecg.modules.land.archive.service.impl.ArchiveCategoryServiceImpl;
import org.jeecg.modules.land.archive.vo.ArchiveCategoryImpactVO;
import org.jeecg.modules.land.archive.vo.ArchiveCategoryMigrateResultVO;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** 档案类别树与删除防线纯单测：全部依赖均为 Mock，不连接数据库。 */
class ArchiveCategoryServiceImplTest {

    /**
     * 纯单测没有 Spring/MyBatis 启动过程，ServiceImpl#removeById 需要 TableInfo
     * 才会走到「逻辑删除」分支；不初始化会 NPE（不是业务缺陷）。
     */
    static {
        TableInfoHelper.initTableInfo(
                new MapperBuilderAssistant(new MybatisConfiguration(), ""), ArchiveCategory.class);
    }

    @Test
    void parentArchiveCountIsSumOfWholeSubtree() {
        ArchiveCategory root = category("root", null, "/root");
        ArchiveCategory child = category("child", "root", "/root/child");
        ArchiveCategory leaf = category("leaf", "child", "/root/child/leaf");
        ArchiveCategory other = category("other", null, "/other");
        ArchiveCategoryMapper mapper = mock(ArchiveCategoryMapper.class);
        when(mapper.selectList(any())).thenReturn(Arrays.asList(root, child, leaf, other));
        when(mapper.countTable("t_archive_file")).thenReturn(1);
        when(mapper.countArchiveGroupByCategory()).thenReturn(Arrays.asList(
                countRow("child", 2), countRow("leaf", 3), countRow("other", 7)));

        ArchiveCategoryServiceImpl service = service(mapper);
        List<ArchiveCategory> tree = service.queryTree(null, null, null);

        assertEquals(5L, tree.get(0).getArchiveCount(), "父类必须包含直接与间接子类");
        assertEquals(5L, tree.get(0).getChildren().get(0).getArchiveCount());
        assertEquals(3L, tree.get(0).getChildren().get(0).getChildren().get(0).getArchiveCount());
        assertEquals(7L, tree.get(1).getArchiveCount());
    }

    @Test
    void deleteRejectsChildrenBeforeCheckingFiles() {
        ArchiveCategoryMapper mapper = mock(ArchiveCategoryMapper.class);
        when(mapper.selectById("root")).thenReturn(category("root", null, "/root"));
        when(mapper.selectCount(any())).thenReturn(2L);
        ArchiveCategoryServiceImpl service = service(mapper);

        JeecgBootException error = assertThrows(JeecgBootException.class, () -> service.deleteCategory("root"));

        assertEquals("该类别下存在 2 个子类别，请先移除子类别", error.getMessage());
        verify(mapper, never()).deleteById("root");
        verify(mapper, never()).countArchiveByCategoryPath(any());
    }

    @Test
    void deleteRejectsFileReferencesWithActualCount() {
        ArchiveCategoryMapper mapper = mock(ArchiveCategoryMapper.class);
        when(mapper.selectById("leaf")).thenReturn(category("leaf", null, "/leaf"));
        when(mapper.selectCount(any())).thenReturn(0L);
        when(mapper.countTable("t_archive_file")).thenReturn(1);
        when(mapper.countArchiveByCategoryPath("/leaf")).thenReturn(3);
        ArchiveCategoryServiceImpl service = service(mapper);

        JeecgBootException error = assertThrows(JeecgBootException.class, () -> service.deleteCategory("leaf"));

        assertEquals("该类别（含子类别）下存在 3 个档案文件，无法移除", error.getMessage());
        verify(mapper, never()).deleteById("leaf");
    }

    @Test
    void deleteSoftDeletesLeafWithoutChildrenOrFileReferences() {
        ArchiveCategoryMapper mapper = mock(ArchiveCategoryMapper.class);
        when(mapper.selectById("leaf")).thenReturn(category("leaf", null, "/leaf"));
        when(mapper.selectCount(any())).thenReturn(0L);
        when(mapper.countTable("t_archive_file")).thenReturn(1);
        when(mapper.countArchiveByCategoryPath("/leaf")).thenReturn(0);
        when(mapper.deleteById("leaf")).thenReturn(1);
        ArchiveCategoryServiceImpl service = service(mapper);

        service.deleteCategory("leaf");

        // @TableLogic 使 BaseMapper.deleteById 在实际 MyBatis 中生成 UPDATE del_flag=1。
        verify(mapper).deleteById("leaf");
    }

    @Test
    void deleteFailsClosedWhenReferenceCheckIsUnavailable() {
        ArchiveCategoryMapper mapper = mock(ArchiveCategoryMapper.class);
        when(mapper.selectById("leaf")).thenReturn(category("leaf", null, "/leaf"));
        when(mapper.selectCount(any())).thenReturn(0L);
        when(mapper.countTable("t_archive_file")).thenReturn(0);
        ArchiveCategoryServiceImpl service = service(mapper);

        JeecgBootException error = assertThrows(JeecgBootException.class, () -> service.deleteCategory("leaf"));

        assertEquals("暂时无法校验该类别下的档案文件引用，请稍后重试", error.getMessage());
        verify(mapper, never()).deleteById("leaf");
    }

    @Test
    void deleteDoesNotReportSuccessWhenSoftDeleteAffectsNoRow() {
        ArchiveCategoryMapper mapper = mock(ArchiveCategoryMapper.class);
        when(mapper.selectById("leaf")).thenReturn(category("leaf", null, "/leaf"));
        when(mapper.selectCount(any())).thenReturn(0L);
        when(mapper.countTable("t_archive_file")).thenReturn(1);
        when(mapper.countArchiveByCategoryPath("/leaf")).thenReturn(0);
        when(mapper.deleteById("leaf")).thenReturn(0);
        ArchiveCategoryServiceImpl service = service(mapper);

        JeecgBootException error = assertThrows(JeecgBootException.class, () -> service.deleteCategory("leaf"));

        assertEquals("类别移除失败，请刷新后重试", error.getMessage());
    }

    @Test
    void controllerReturnsActualReferenceFailureMessage() {
        IArchiveCategoryService service = mock(IArchiveCategoryService.class);
        doThrow(new JeecgBootException("该类别（含子类别）下存在 3 个档案文件，无法移除"))
                .when(service).deleteCategory("leaf");
        ArchiveCategoryController controller = new ArchiveCategoryController();
        ReflectionTestUtils.setField(controller, "archiveCategoryService", service);

        Result<?> result = controller.delete("leaf");

        assertFalse(result.isSuccess());
        assertEquals("该类别（含子类别）下存在 3 个档案文件，无法移除", result.getMessage());
    }

    private static ArchiveCategoryServiceImpl service(ArchiveCategoryMapper mapper) {
        ArchiveCategoryServiceImpl service = new ArchiveCategoryServiceImpl();
        ReflectionTestUtils.setField(service, "baseMapper", mapper);
        return service;
    }

    // ==================================================================
    // 迁移并移除 / 合并（2026-12-01）
    // ==================================================================

    @Test
    void migrateMovesSubtreeFilesThenRemovesWholeSubtree() {
        ArchiveCategoryMapper mapper = mock(ArchiveCategoryMapper.class);
        IArchiveLogService logService = mock(IArchiveLogService.class);
        ArchiveMapper archiveMapper = mock(ArchiveMapper.class);
        ArchiveCategory source = category("cat", null, "/cat");
        ArchiveCategory target = category("target", null, "/target");
        when(mapper.selectById("cat")).thenReturn(source);
        when(mapper.selectById("target")).thenReturn(target);
        when(mapper.selectBatchIds(any())).thenReturn(Arrays.asList(source, target));
        when(mapper.countTable("t_archive_file")).thenReturn(1);
        when(mapper.countArchiveByCategoryPath("/cat")).thenReturn(3);
        when(mapper.countFilesGroupByArchive("/cat")).thenReturn(Arrays.asList(
                archiveCountRow("a1", 2), archiveCountRow("a2", 1)));
        when(mapper.migrateFilesCategory(any(), any(), any(), any())).thenReturn(3);
        when(mapper.softDeleteByPathPrefix(any(), any())).thenReturn(2);
        when(archiveMapper.selectBatchIds(any())).thenReturn(Arrays.asList(
                new Archive().setId("a1").setArchiveNo("DA-0001"),
                new Archive().setId("a2").setArchiveNo("DA-0002")));

        ArchiveCategoryMigrateResultVO result = service(mapper, logService, archiveMapper)
                .deleteWithMigrate(new ArchiveCategoryMigrateDTO().setId("cat").setTargetCategoryId("target"));

        assertEquals(3, result.getMigratedFileCount(), "迁移数必须是库内真实行数");
        assertEquals(2, result.getRemovedCategoryCount(), "整棵子树（含自身）一起移除");
        assertEquals(2, result.getAffectedArchiveCount());
        assertEquals("target", result.getTargetCategoryId());
        // 冗余列必须一起改写，否则按类别的检索/统计还算在旧类别上
        verify(mapper).migrateFilesCategory("/cat", "target", "/target", "target");
        verify(mapper).softDeleteByPathPrefix(eq("/cat"), any());
        // 一个案卷一条迁移记录（不是一文件一条）
        verify(logService, times(2)).record(any(), any(), eq(ArchiveLog.ACTION_EDIT), any(), any());
    }

    @Test
    void migrateRequiresTargetCategoryWhenSubtreeHasFiles() {
        ArchiveCategoryMapper mapper = mock(ArchiveCategoryMapper.class);
        when(mapper.selectById("cat")).thenReturn(category("cat", null, "/cat"));
        when(mapper.countTable("t_archive_file")).thenReturn(1);
        when(mapper.countArchiveByCategoryPath("/cat")).thenReturn(3);
        ArchiveCategoryServiceImpl service = service(mapper);

        JeecgBootException error = assertThrows(JeecgBootException.class,
                () -> service.deleteWithMigrate(new ArchiveCategoryMigrateDTO().setId("cat")));

        assertTrue(error.getMessage().contains("3 个档案文件"));
        assertTrue(error.getMessage().contains("请先选择这些文件要迁移到的类别"));
        verify(mapper, never()).migrateFilesCategory(any(), any(), any(), any());
        verify(mapper, never()).softDeleteByPathPrefix(any(), any());
    }

    @Test
    void migrateRejectsTargetInsideRemovedSubtree() {
        ArchiveCategoryMapper mapper = mock(ArchiveCategoryMapper.class);
        when(mapper.selectById("cat")).thenReturn(category("cat", null, "/cat"));
        when(mapper.selectById("inner")).thenReturn(category("inner", "cat", "/cat/inner"));
        when(mapper.countTable("t_archive_file")).thenReturn(1);
        when(mapper.countArchiveByCategoryPath("/cat")).thenReturn(2);
        ArchiveCategoryServiceImpl service = service(mapper);

        JeecgBootException error = assertThrows(JeecgBootException.class,
                () -> service.deleteWithMigrate(
                        new ArchiveCategoryMigrateDTO().setId("cat").setTargetCategoryId("inner")));

        assertEquals("不能把文件迁到正在移除的类别自身或其子类别中", error.getMessage());
        verify(mapper, never()).migrateFilesCategory(any(), any(), any(), any());
    }

    @Test
    void migrateRejectsDisabledOrNonLeafTarget() {
        ArchiveCategoryMapper mapper = mock(ArchiveCategoryMapper.class);
        ArchiveCategory disabled = category("off", null, "/off").setStatus(ArchiveCategory.STATUS_DISABLED);
        ArchiveCategory parent = category("parent", null, "/parent").setIsLeaf(0);
        when(mapper.selectById("cat")).thenReturn(category("cat", null, "/cat"));
        when(mapper.selectById("off")).thenReturn(disabled);
        when(mapper.selectById("parent")).thenReturn(parent);
        when(mapper.countTable("t_archive_file")).thenReturn(1);
        when(mapper.countArchiveByCategoryPath("/cat")).thenReturn(1);
        ArchiveCategoryServiceImpl service = service(mapper);

        JeecgBootException disabledError = assertThrows(JeecgBootException.class,
                () -> service.deleteWithMigrate(
                        new ArchiveCategoryMigrateDTO().setId("cat").setTargetCategoryId("off")));
        assertEquals("目标类别「off」已停用，不能作为迁移目标", disabledError.getMessage());

        JeecgBootException parentError = assertThrows(JeecgBootException.class,
                () -> service.deleteWithMigrate(
                        new ArchiveCategoryMigrateDTO().setId("cat").setTargetCategoryId("parent")));
        assertEquals("「parent」还有下级类别，请选择到最末一级", parentError.getMessage());
    }

    @Test
    void emptySubtreeIsRemovedWithoutMigration() {
        ArchiveCategoryMapper mapper = mock(ArchiveCategoryMapper.class);
        IArchiveLogService logService = mock(IArchiveLogService.class);
        when(mapper.selectById("cat")).thenReturn(category("cat", null, "/cat"));
        when(mapper.countTable("t_archive_file")).thenReturn(1);
        when(mapper.countArchiveByCategoryPath("/cat")).thenReturn(0);
        when(mapper.softDeleteByPathPrefix(any(), any())).thenReturn(4);
        ArchiveCategoryServiceImpl service = service(mapper, logService, mock(ArchiveMapper.class));

        ArchiveCategoryMigrateResultVO result = service.deleteWithMigrate(
                new ArchiveCategoryMigrateDTO().setId("cat"));

        assertEquals(4, result.getRemovedCategoryCount(), "空子树（父+3子类别）一次删掉");
        assertEquals(0, result.getMigratedFileCount());
        assertNull(result.getTargetCategoryId());
        verify(mapper, never()).migrateFilesCategory(any(), any(), any(), any());
        verify(logService, never()).record(any(), any(), any(), any(), any());
    }

    @Test
    void impactReportsRealSubtreeNumbers() {
        ArchiveCategoryMapper mapper = mock(ArchiveCategoryMapper.class);
        when(mapper.selectById("cat")).thenReturn(category("cat", null, "/cat"));
        when(mapper.selectBatchIds(any())).thenReturn(Arrays.asList(category("cat", null, "/cat")));
        when(mapper.countTable("t_archive_file")).thenReturn(1);
        when(mapper.countFilesGroupByArchive("/cat")).thenReturn(Arrays.asList(
                archiveCountRow("a1", 2), archiveCountRow("a2", 1)));
        when(mapper.selectCount(any())).thenReturn(2L);
        ArchiveCategoryServiceImpl service = service(mapper);

        ArchiveCategoryImpactVO impact = service.queryImpact("cat");

        assertEquals(3L, impact.getFileCount());
        assertEquals(2L, impact.getArchiveCount());
        assertEquals(1L, impact.getDescendantCategoryCount(), "子树数扣掉自身");
    }

    private static ArchiveCategoryServiceImpl service(ArchiveCategoryMapper mapper,
                                                      IArchiveLogService logService,
                                                      ArchiveMapper archiveMapper) {
        ArchiveCategoryServiceImpl service = service(mapper);
        ReflectionTestUtils.setField(service, "archiveLogService", logService);
        ReflectionTestUtils.setField(service, "archiveMapper", archiveMapper);
        return service;
    }

    private static Map<String, Object> archiveCountRow(String archiveId, long count) {
        Map<String, Object> row = new HashMap<>();
        row.put("archiveId", archiveId);
        row.put("cnt", count);
        return row;
    }

    private static ArchiveCategory category(String id, String parentId, String path) {
        return new ArchiveCategory()
                .setId(id)
                .setParentId(parentId)
                .setPath(path)
                .setName(id)
                // 夹具默认按「可挂档案的叶子类别」构造；要测非叶子时显式 setIsLeaf(0)
                .setIsLeaf(1)
                .setStatus(ArchiveCategory.STATUS_ENABLED)
                .setDelFlag(0);
    }

    private static Map<String, Object> countRow(String categoryId, long count) {
        Map<String, Object> row = new HashMap<>();
        row.put("categoryId", categoryId);
        row.put("cnt", count);
        return row;
    }
}
