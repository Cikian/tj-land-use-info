package org.jeecg.modules.land.common.vo;

import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.experimental.Accessors;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.List;

/**
 * 压缩包解压结果（{@code POST /land/common/archive/extract} 的返回值）。
 *
 * <p>对应实现 {@code org.jeecg.modules.land.common.util.ArchiveExtractSupport}。
 *
 * <p><b>★ 为什么把「跳过的条目」也返回给前端</b>：
 * 一个 50 个文件的压缩包解开 47 个，用户必须知道另外 3 个为什么没进来
 * （格式不在白名单 / 系统临时文件 / 超过上限）——否则他会以为「系统吞了我的文件」，
 * 而这类问题又不可能靠看日志自查。
 *
 * <p><b>★ 为什么 {@code files} 里的 {@code storePath} 是相对路径</b>：
 * 与上传接口同一个口径，前端把它原样交给 {@code /land/data/attachment/save}
 * 或 {@code /land/archive/add} 即可；预览地址由前端按部署环境拼。
 */
@Data
@Accessors(chain = true)
@EqualsAndHashCode(callSuper = false)
public class ArchiveExtractVO implements Serializable {

    private static final long serialVersionUID = 1L;

    /** 压缩包格式：zip / 7z / rar */
    private String format;

    /** 压缩包原始文件名（前端提示用，如「材料.zip 已解出 12 个文件」） */
    private String archiveName;

    /** 实际解出的文件数 */
    private int total;

    /** 被跳过的条目数 */
    private int skippedCount;

    /** 解出的文件（每个都可以直接登记成一条附件 / 卷内文件） */
    private List<FileItem> files = new ArrayList<>();

    /** 没解出来的条目与原因 */
    private List<SkippedItem> skipped = new ArrayList<>();

    /** 一个解出的文件 */
    @Data
    @Accessors(chain = true)
    public static class FileItem implements Serializable {

        private static final long serialVersionUID = 1L;

        /** 显示用文件名（已拉平，重名带 (2) 这类序号） */
        private String fileName;

        /** 小写扩展名（不含点） */
        private String fileExt;

        /** 字节数 */
        private Long fileSize;

        /** 相对上传根目录的存储路径（不带前导斜杠） */
        private String storePath;
    }

    /** 一个被跳过的条目 */
    @Data
    @Accessors(chain = true)
    public static class SkippedItem implements Serializable {

        private static final long serialVersionUID = 1L;

        /** 压缩包内的文件名（已拉平） */
        private String name;

        /** 跳过原因（中文，直接展示给用户） */
        private String reason;
    }
}
