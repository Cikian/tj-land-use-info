package org.jeecg.modules.land.common.controller;

import org.jeecg.common.api.vo.Result;
import org.jeecg.modules.land.common.dto.ArchiveExtractDTO;
import org.jeecg.modules.land.common.vo.ArchiveExtractVO;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.test.util.ReflectionTestUtils;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 解压接口的「路径闸门」（纯单测：直接 new 一个 Controller 调方法，不起 Spring、不连库）。
 *
 * <p>为什么这几条必须写：本接口接受前端传来的 <b>storePath</b>，
 * 一旦漏掉校验，就是「让调用方指定服务器上要读哪个文件」——旧系统
 * {@code /pdf/render?filePath=} 的任意文件读取漏洞就是这么来的。
 * 解压本身的行为已由 {@code ArchiveExtractSupportTest} 覆盖，这里只钉住入口。
 */
class ArchiveExtractControllerTest {

    @TempDir
    Path tempDir;

    private ArchiveExtractController controller;

    @BeforeEach
    void setUp() {
        controller = new ArchiveExtractController();
        // @Value("${jeecg.path.upload}") 在单测里没有 Spring，用反射补上临时上传根目录
        ReflectionTestUtils.setField(controller, "uploadRoot", tempDir.toFile().getAbsolutePath());
    }

    @Test
    void extractWritesIntoArchiveOwnDirectory() throws Exception {
        // 模拟真实链路：前端用 biz=facility/attachment/2026/12 上传，拿到同款 storePath
        String relativeDir = "facility/attachment/2026/12";
        File dir = new File(tempDir.toFile(), relativeDir);
        assertTrue(dir.mkdirs() || dir.isDirectory());
        File archive = new File(dir, "材料_1764740000000.zip");
        writeZip(archive, new String[]{"规划/可研批复.pdf", "施工许可.pdf"});

        ArchiveExtractDTO body = new ArchiveExtractDTO();
        body.setStorePath(relativeDir + "/" + archive.getName());
        body.setArchiveName("材料.zip");
        Result<ArchiveExtractVO> result = controller.extract(body);

        assertTrue(result.isSuccess(), result.getMessage());
        ArchiveExtractVO vo = result.getResult();
        assertEquals(2, vo.getTotal());
        assertEquals("zip", vo.getFormat());
        for (ArchiveExtractVO.FileItem item : vo.getFiles()) {
            // 落盘目录 = 压缩包所在目录（分类是库里的字段，不在磁盘目录上）
            assertTrue(item.getStorePath().startsWith(relativeDir + "/"), item.getStorePath());
            assertTrue(new File(tempDir.toFile(), item.getStorePath()).isFile(),
                    "解出的文件必须真的在磁盘上：" + item.getStorePath());
        }
        // 解压出来的文件与压缩包同目录：数一下至少有「压缩包 + 2 个文件」
        String[] names = dir.list();
        assertTrue(names != null && names.length >= 3, "解压后目录里应有压缩包与解出的文件");
    }

    @Test
    void acceptLeadingSlashLikeJeecgUploadReturns() throws Exception {
        // 大屏端的 buildBizPath 带前导斜杠，上传接口原样回给前端 → storePath 以 / 开头
        File dir = new File(tempDir.toFile(), "archive/2026/12");
        assertTrue(dir.mkdirs() || dir.isDirectory());
        File archive = new File(dir, "材料.zip");
        writeZip(archive, new String[]{"可研批复.pdf"});

        ArchiveExtractDTO body = new ArchiveExtractDTO();
        body.setStorePath("/archive/2026/12/" + archive.getName());
        Result<ArchiveExtractVO> result = controller.extract(body);

        assertTrue(result.isSuccess(), result.getMessage());
        assertEquals(1, result.getResult().getTotal());
    }

    @Test
    void rejectsPathTraversal() {
        ArchiveExtractDTO body = new ArchiveExtractDTO();
        body.setStorePath("../../etc/passwd.zip");
        Result<ArchiveExtractVO> result = controller.extract(body);

        assertFalse(result.isSuccess());
        assertTrue(result.getMessage().contains("路径穿越") || result.getMessage().contains("不合法"),
                result.getMessage());
    }

    @Test
    void rejectsAbsoluteDrivePath() {
        ArchiveExtractDTO body = new ArchiveExtractDTO();
        body.setStorePath("C:/windows/temp/x.zip");
        Result<ArchiveExtractVO> result = controller.extract(body);

        assertFalse(result.isSuccess());
        assertTrue(result.getMessage().contains("不合法"), result.getMessage());
    }

    @Test
    void rejectsMissingFileAndNonArchiveExt() throws Exception {
        ArchiveExtractDTO missing = new ArchiveExtractDTO();
        missing.setStorePath("facility/attachment/2026/12/not-exists.zip");
        Result<ArchiveExtractVO> missingResult = controller.extract(missing);
        assertFalse(missingResult.isSuccess());
        assertTrue(missingResult.getMessage().contains("不存在"), missingResult.getMessage());

        // 扩展名不是压缩包：即便文件真实存在也不解（防止前端传错路径去「解」普通文件）
        File dir = new File(tempDir.toFile(), "facility/attachment/2026/12");
        assertTrue(dir.mkdirs() || dir.isDirectory());
        File pdf = new File(dir, "可研批复.pdf");
        try (FileOutputStream os = new FileOutputStream(pdf)) {
            os.write("x".getBytes(StandardCharsets.UTF_8));
        }
        ArchiveExtractDTO wrongExt = new ArchiveExtractDTO();
        wrongExt.setStorePath("facility/attachment/2026/12/" + pdf.getName());
        Result<ArchiveExtractVO> wrongExtResult = controller.extract(wrongExt);
        assertFalse(wrongExtResult.isSuccess());
        assertTrue(wrongExtResult.getMessage().contains("zip"), wrongExtResult.getMessage());
    }

    @Test
    void rejectsBlankStorePath() {
        Result<ArchiveExtractVO> result = controller.extract(new ArchiveExtractDTO());
        assertFalse(result.isSuccess());
        assertTrue(result.getMessage().contains("路径"), result.getMessage());
    }

    private void writeZip(File target, String[] entryNames) throws Exception {
        try (ZipOutputStream zos = new ZipOutputStream(new FileOutputStream(target), StandardCharsets.UTF_8)) {
            for (String name : entryNames) {
                zos.putNextEntry(new ZipEntry(name));
                zos.write(("内容：" + name).getBytes(StandardCharsets.UTF_8));
                zos.closeEntry();
            }
        }
    }
}
