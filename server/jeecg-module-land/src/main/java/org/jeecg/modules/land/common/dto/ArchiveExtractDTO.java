package org.jeecg.modules.land.common.dto;

import lombok.Data;

import java.io.Serializable;

/**
 * 压缩包解压请求（{@code POST /land/common/archive/extract}）。
 *
 * <p><b>★ 只接受「已上传文件的相对存储路径」，不接受绝对路径</b>：
 * 路径穿越的老账（旧 tj-sfw 的 {@code /pdf/render?filePath=} 任意文件读取）
 * 就是从这里破的。服务端自己把相对路径拼到 {@code jeecg.path.upload} 下，
 * 并做 canonicalPath 越界校验（见 {@code ArchiveExtractController#resolveArchiveFile}）。
 *
 * <p>落盘目录同理：不比前端传，直接取压缩包所在目录 ——
 * 「解压到哪」在这个业务里只有一个正确答案：和压缩包放在一起
 * （{@code 分类}在库里是字段，不在磁盘目录上）。
 */
@Data
public class ArchiveExtractDTO implements Serializable {

    private static final long serialVersionUID = 1L;

    /** 压缩包的相对存储路径（jeecg 上传接口 {@code /sys/common/upload} 返回的那个值） */
    private String storePath;

    /**
     * 压缩包原始文件名，仅用于日志与前端提示回显（如「材料.zip 已解出 12 个文件」）。
     * 不传时用磁盘文件名兜底 —— 判断格式看的是扩展名，两者一致。
     */
    private String archiveName;
}
