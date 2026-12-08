package org.jeecg.modules.land.common.controller;

import io.swagger.annotations.Api;
import io.swagger.annotations.ApiOperation;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang.StringUtils;
import org.apache.shiro.authz.annotation.Logical;
import org.apache.shiro.authz.annotation.RequiresPermissions;
import org.jeecg.common.api.vo.Result;
import org.jeecg.common.exception.JeecgBootException;
import org.jeecg.modules.land.common.dto.ArchiveExtractDTO;
import org.jeecg.modules.land.common.util.ArchiveExtractSupport;
import org.jeecg.modules.land.common.vo.ArchiveExtractVO;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.io.File;

/**
 * @Description: 压缩包解压（附件 / 档案上传 zip、7z、rar 后按分类展开）
 * @Author: 星际空间（天津）科技发展有限公司
 * @Date: 2026-12-03
 * @Version V1.0
 *
 * <p><b>为什么是一个公共接口而不是各模块一套</b>：「把压缩包里的文件摊到当前分类下」
 * 这件事在数据管理（附件，分类=材料类型）与档案管理（卷内文件，分类=档案类别）里
 * 是完全一样的操作 —— 解压、拉平、过滤、落盘，区别只在「谁来登记元数据」。
 * 解压逻辑只写一份，登记仍由各自原有的保存入口完成（附件走 {@code /land/data/attachment/save}，
 * 档案随 {@code /land/archive/add|edit} 一起提交），这样两个模块的业务校验一行都不用动。
 *
 * <p><b>接口一览</b>：
 * <pre>
 *   POST /land/common/archive/extract  解压已上传的压缩包，返回解出的文件清单
 * </pre>
 *
 * <p><b>★ 权限为什么是 OR</b>：同一个接口被两个模块调用，
 * 附件页的用户只持有 {@code land:data:attachment}，档案页的用户只持有
 * {@code land:archive:add|edit}（看档案列表只需要 {@code list}，但能上传就一定持有 add 或 edit）。
 * 只写一个权限码必然把另一边全部 403。用 OR 后「任一权限即可」，
 * 越权面没有扩大：能拿到这两个权限之一的角色本来就能往这两个位置写文件。
 *
 * <p><b>★ 不做的事</b>：
 * <ul>
 *   <li>不落库：本接口只把文件写到磁盘并回清单，登记由调用方的原保存接口完成
 *       （否则就要在这里复制附件/档案两套校验与变更留痕）；</li>
 *   <li>不解压压缩包里的压缩包（不递归，见 {@link ArchiveExtractSupport} 的守卫说明）；</li>
 *   <li>不删压缩包：是否移除原件由调用方按「解压成功与否」决定
 *       （业务口径 2026-12-03：解压成功后不留压缩包，失败则按普通文件保留）。</li>
 * </ul>
 */
@Slf4j
@Api(tags = "公共-压缩包解压")
@RestController
@RequestMapping("/land/common/archive")
public class ArchiveExtractController {

    /** 数据管理 · 附件权限（与 LandAttachmentController 同一个码） */
    private static final String PERM_ATTACHMENT = "land:data:attachment";
    /** 档案 · 新增（新增档案时上传卷内文件的人持有它） */
    private static final String PERM_ARCHIVE_ADD = "land:archive:add";
    /** 档案 · 编辑（编辑档案时补传卷内文件的人持有它） */
    private static final String PERM_ARCHIVE_EDIT = "land:archive:edit";

    /** 上传根目录（与 jeecg 通用上传接口同一个配置项） */
    @Value("${jeecg.path.upload}")
    private String uploadRoot;

    /**
     * 解压已上传的压缩包，把文件拉平写到压缩包所在目录，返回可登记的清单。
     *
     * <p>返回体：
     * <pre>
     *   { format: "zip", archiveName: "材料.zip", total: 12, skippedCount: 1,
     *     files:   [{ fileName, fileExt, fileSize, storePath }],
     *     skipped: [{ name, reason }] }
     * </pre>
     * {@code total = 0} 表示一个文件都没解出来（全被白名单/上限挡掉，或包是空的），
     * 调用方应当把压缩包本身按普通文件保留 —— 否则用户选中「解压」传了一个空包，
     * 结果什么都没留下，看起来就是「文件丢了」。
     */
    @ApiOperation(value = "压缩包解压",
            notes = "storePath 为已上传压缩包的相对路径；按 zip/7z/rar 解压并拉平到同目录")
    @RequiresPermissions(value = {PERM_ATTACHMENT, PERM_ARCHIVE_ADD, PERM_ARCHIVE_EDIT}, logical = Logical.OR)
    @PostMapping(value = "/extract")
    public Result<ArchiveExtractVO> extract(@RequestBody ArchiveExtractDTO body) {
        if (body == null || StringUtils.isBlank(body.getStorePath())) {
            return Result.error("缺少压缩包存储路径");
        }
        File archiveFile;
        String relativeDir;
        try {
            Resolved resolved = resolveArchiveFile(body.getStorePath());
            archiveFile = resolved.file;
            relativeDir = resolved.relativeDir;
        } catch (JeecgBootException e) {
            return Result.error(e.getMessage());
        }
        if (!ArchiveExtractSupport.isArchive(StringUtils.defaultIfBlank(
                body.getArchiveName(), archiveFile.getName()))) {
            return Result.error("不是可解压的压缩包（仅支持 zip / rar / 7z）");
        }
        File targetDir = relativeDir.isEmpty()
                ? new File(uploadRoot)
                : new File(uploadRoot, relativeDir.replace('/', File.separatorChar));
        try {
            ArchiveExtractVO result = ArchiveExtractSupport.extract(
                    archiveFile,
                    StringUtils.defaultIfBlank(body.getArchiveName(), archiveFile.getName()),
                    relativeDir,
                    targetDir);
            return Result.OK("解压完成", result);
        } catch (JeecgBootException e) {
            // 格式不支持 / RAR5 / 超出上限 / 包损坏：这些是「用户能看懂并自己决定怎么办」的原因，
            // 原样回给前端（前端会连同「压缩包按原样保留」一起提示）
            log.warn("压缩包解压失败：storePath={}, 原因={}", body.getStorePath(), e.getMessage());
            return Result.error(e.getMessage());
        } catch (Exception e) {
            log.error("压缩包解压异常：storePath={}", body.getStorePath(), e);
            return Result.error("解压失败：" + StringUtils.defaultIfBlank(e.getMessage(), "未知错误"));
        }
    }

    // ==================================================================
    // 内部工具
    // ==================================================================

    /** 解析结果：磁盘文件 + 它相对上传根目录的目录（用于拼解压后的 storePath） */
    private static final class Resolved {
        private final File file;
        private final String relativeDir;

        Resolved(File file, String relativeDir) {
            this.file = file;
            this.relativeDir = relativeDir;
        }
    }

    /**
     * 「相对存储路径 → 磁盘文件」，规则与
     * {@code LandAttachmentServiceImpl#normalizeStorePath} / {@code #resolveAbsolutePath} 一致。
     *
     * <p>★ 写侧（归一）+ 读侧（canonicalPath 越界）两件事都要做：
     * 只判字符串里没有 {@code ..} 挡不住符号链接、重复分隔符、
     * 以及 Windows 上 {@code C:foo} 这类相对盘符路径。规范化之后再要求
     * 「必须落在上传根目录之内」，才是真正闭合的检查。
     */
    private Resolved resolveArchiveFile(String storePath) {
        String normalized = StringUtils.defaultString(storePath).trim().replace('\\', '/');
        if (normalized.contains("..")) {
            throw new JeecgBootException("存储路径不合法（包含「..」，疑似路径穿越）");
        }
        if (normalized.contains(":")) {
            throw new JeecgBootException("存储路径不合法（疑似盘符绝对路径）");
        }
        while (normalized.startsWith("/")) {
            normalized = normalized.substring(1);
        }
        while (normalized.contains("//")) {
            normalized = normalized.replace("//", "/");
        }
        if (normalized.isEmpty()) {
            throw new JeecgBootException("缺少压缩包存储路径");
        }
        File root = new File(uploadRoot);
        File target = new File(root, normalized.replace('/', File.separatorChar));
        String rootPath;
        String targetPath;
        try {
            rootPath = root.getCanonicalPath();
            targetPath = target.getCanonicalPath();
        } catch (Exception e) {
            throw new JeecgBootException("压缩包路径解析失败，请重新上传");
        }
        if (!targetPath.startsWith(rootPath + File.separator) && !targetPath.equals(rootPath)) {
            log.warn("压缩包路径越出上传根目录，已拒绝：storePath={}, target={}", storePath, targetPath);
            throw new JeecgBootException("存储路径不合法（越出上传目录）");
        }
        if (!target.isFile()) {
            throw new JeecgBootException("压缩包在服务器上不存在，可能已被清理，请重新上传");
        }
        int slash = normalized.lastIndexOf('/');
        String relativeDir = slash > 0 ? normalized.substring(0, slash) : "";
        return new Resolved(target, relativeDir);
    }
}
