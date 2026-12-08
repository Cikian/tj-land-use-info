package org.jeecg.modules.land.common.util;

import org.apache.commons.compress.archivers.sevenz.SevenZArchiveEntry;
import org.apache.commons.compress.archivers.sevenz.SevenZMethod;
import org.apache.commons.compress.archivers.sevenz.SevenZOutputFile;
import org.jeecg.common.exception.JeecgBootException;
import org.jeecg.modules.land.common.vo.ArchiveExtractVO;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 压缩包解压的纯单测（不连库、不启 Spring）。
 *
 * <p>为什么这些断言值得写：解压是本项目**唯一**「服务端主动展开用户上传内容」的地方，
 * 一次改错就能把 {@code ../../x.pdf} 写到上传目录之外、或者让 jsp 落进静态资源目录。
 * 这些用例就是那几道闸的回归护栏（对应 {@code ArchiveExtractSupport} 类注释里的五条守卫）。
 *
 * <p>★ 没覆盖 rar 的正常解压：junrar 只有「读」没有「写」，测试里造不出合法的 rar 包。
 * 因此 rar 只测「坏包给出可读错误」这一条；真实 rar 需要在部署环境用样本包手工验
 * （见《附件与档案压缩包解压-实现说明》的验收清单）。
 */
class ArchiveExtractSupportTest {

    @TempDir
    Path tempDir;

    // ==================================================================
    // zip
    // ==================================================================

    @Test
    void extractZipFlattensAndKeepsChineseNames() throws Exception {
        File archive = zipOf("材料.zip", StandardCharsets.UTF_8,
                new String[]{"规划/可研批复.pdf", "规划/初设批复.pdf", "施工许可.pdf"},
                new byte[][]{bytes("A"), bytes("BB"), bytes("CCC")});
        File target = newDir("out1");

        ArchiveExtractVO result = ArchiveExtractSupport.extract(
                archive, "材料.zip", "facility/attachment/2026/12", target);

        assertEquals("zip", result.getFormat());
        assertEquals(3, result.getTotal());
        assertEquals(0, result.getSkippedCount());
        // 拉平：三层目录里的文件都落在同一层，名字去掉目录部分
        List<String> names = new ArrayList<>();
        for (ArchiveExtractVO.FileItem item : result.getFiles()) {
            names.add(item.getFileName());
            assertEquals("pdf", item.getFileExt());
            // storePath 必须是「相对上传根目录」且与压缩包同目录
            assertTrue(item.getStorePath().startsWith("facility/attachment/2026/12/"),
                    "storePath 应落在压缩包所在目录：" + item.getStorePath());
            File onDisk = new File(target, item.getStorePath()
                    .substring("facility/attachment/2026/12/".length()));
            assertTrue(onDisk.isFile(), "解出的文件必须真的写在磁盘上：" + onDisk);
        }
        assertTrue(names.contains("可研批复.pdf"), names.toString());
        assertTrue(names.contains("初设批复.pdf"), names.toString());
        assertTrue(names.contains("施工许可.pdf"), names.toString());
        // 内容也要对：按显示名找回对应文件，比对字节数
        for (ArchiveExtractVO.FileItem item : result.getFiles()) {
            long expected = "可研批复.pdf".equals(item.getFileName()) ? 1L
                    : ("初设批复.pdf".equals(item.getFileName()) ? 2L : 3L);
            assertEquals(Long.valueOf(expected), item.getFileSize(), item.getFileName());
        }
    }

    @Test
    void extractZipRenamesDuplicateNamesAfterFlattening() throws Exception {
        File archive = zipOf("重复.zip", StandardCharsets.UTF_8,
                new String[]{"A/报告.pdf", "B/报告.pdf", "C/报告.pdf"},
                new byte[][]{bytes("1"), bytes("2"), bytes("3")});
        File target = newDir("out2");

        ArchiveExtractVO result = ArchiveExtractSupport.extract(
                archive, "重复.zip", "archive/2026/12", target);

        assertEquals(3, result.getTotal());
        List<String> names = new ArrayList<>();
        for (ArchiveExtractVO.FileItem item : result.getFiles()) {
            names.add(item.getFileName());
        }
        // 拉平后重名必须加序号，否则两条附件显示成同名、用户分不清
        assertTrue(names.contains("报告.pdf"), names.toString());
        assertTrue(names.contains("报告(2).pdf"), names.toString());
        assertTrue(names.contains("报告(3).pdf"), names.toString());
    }

    /**
     * 危险条目：路径穿越、jsp、系统垃圾、无扩展名、白名单外。
     * 判定标准是「跳过 + 给原因」，且穿越名不能在上传目录之外落任何文件。
     */
    @Test
    void extractZipDropsDangerousAndJunkEntries() throws Exception {
        File archive = zipOf("危险.zip", StandardCharsets.UTF_8,
                new String[]{
                        "../../逃出去.pdf",
                        "shell.jsp",
                        "__MACOSX/._可研批复.pdf",
                        "Thumbs.db",
                        "没有扩展名",
                        "安装包.exe",
                        "照片.psd",
                        "正常.pdf"
                },
                new byte[][]{bytes("1"), bytes("2"), bytes("3"), bytes("4"),
                        bytes("5"), bytes("6"), bytes("7"), bytes("8")});
        File target = newDir("out3");

        ArchiveExtractVO result = ArchiveExtractSupport.extract(
                archive, "危险.zip", "facility/attachment/2026/12", target);

        // 穿越名本身是合法 pdf：按「拉平成普通文件名」解出，而不是整条拒掉
        assertEquals(2, result.getTotal(), "「逃出去.pdf」与「正常.pdf」应当被解出");
        assertEquals("正常.pdf", result.getFiles().get(1).getFileName());
        assertEquals(6, result.getSkippedCount());

        // 穿越名只剩最后一段，落盘路径由服务端生成 ⇒ 上传目录之外不会有任何东西
        assertTrue(containsPrefix(target, "逃出去"), "穿越条目应被拉平成目标目录内的普通文件");
        assertFalse(new File(tempDir.toFile(), "逃出去.pdf").exists(),
                "不得在上传目录之外落盘");
        assertFalse(new File(tempDir.toFile().getParentFile(), "逃出去.pdf").exists(),
                "不得在上传目录之外落盘（上一级）");

        String reasons = result.getSkipped().toString();
        assertTrue(reasons.contains("不允许的文件类型（jsp）"), reasons);
        assertTrue(reasons.contains("系统临时文件"), reasons);
        assertTrue(reasons.contains("没有扩展名"), reasons);
        assertTrue(reasons.contains("不允许的文件类型（exe）"), reasons);
        assertTrue(reasons.contains("不支持的文件类型（psd）"), reasons);
    }

    /**
     * Windows 打的 zip：中文名是 GBK 且不写 UTF-8 标志位。
     * 这一步如果退化，用户上传的压缩包会解出一堆乱码文件名。
     */
    @Test
    void extractGbkNamedZipFallsBackToGbk() throws Exception {
        File archive = zipOf("gbk.zip", Charset.forName("GBK"),
                new String[]{"可研批复.pdf", "初设批复.pdf"},
                new byte[][]{bytes("x"), bytes("y")});
        File target = newDir("out4");

        ArchiveExtractVO result = ArchiveExtractSupport.extract(
                archive, "gbk.zip", "facility/attachment/2026/12", target);

        assertEquals(2, result.getTotal());
        List<String> names = new ArrayList<>();
        for (ArchiveExtractVO.FileItem item : result.getFiles()) {
            names.add(item.getFileName());
        }
        assertTrue(names.contains("可研批复.pdf"), "GBK 条目名必须正确解码：" + names);
        assertTrue(names.contains("初设批复.pdf"), "GBK 条目名必须正确解码：" + names);
    }

    // ==================================================================
    // 7z
    // ==================================================================

    @Test
    void extractSevenZWorks() throws Exception {
        File archive = sevenZOf("材料.7z", new String[]{"规划/可研批复.pdf", "施工许可.pdf"},
                new byte[][]{bytes("hello"), bytes("world")});
        File target = newDir("out5");

        ArchiveExtractVO result = ArchiveExtractSupport.extract(
                archive, "材料.7z", "archive/2026/12", target);

        assertEquals("7z", result.getFormat());
        assertEquals(2, result.getTotal());
        List<String> names = new ArrayList<>();
        for (ArchiveExtractVO.FileItem item : result.getFiles()) {
            names.add(item.getFileName());
        }
        assertTrue(names.contains("可研批复.pdf"), names.toString());
        assertTrue(names.contains("施工许可.pdf"), names.toString());
    }

    // ==================================================================
    // rar
    // ==================================================================

    @Test
    void extractBrokenRarGivesReadableMessage() throws Exception {
        File archive = new File(tempDir.toFile(), "坏了.rar");
        try (OutputStream os = new FileOutputStream(archive)) {
            os.write("Rar!\u001a\u0007\u0000这不是一个真正的压缩包".getBytes(StandardCharsets.UTF_8));
        }
        File target = newDir("out6");

        JeecgBootException e = assertThrows(JeecgBootException.class, () ->
                ArchiveExtractSupport.extract(archive, "坏了.rar", "archive/2026/12", target));
        // 文案要给用户看，不能是 RarException 的类名堆栈
        assertTrue(e.getMessage().contains("无法解析") || e.getMessage().contains("RAR5"),
                e.getMessage());
    }

    // ==================================================================
    // 上限与工具方法
    // ==================================================================

    @Test
    void extractStopsAtEntryLimit() throws Exception {
        int total = ArchiveExtractSupport.MAX_ENTRIES + 5;
        String[] names = new String[total];
        byte[][] contents = new byte[total][];
        for (int i = 0; i < total; i++) {
            names[i] = "file" + i + ".pdf";
            contents[i] = bytes("x");
        }
        File archive = zipOf("多.zip", StandardCharsets.UTF_8, names, contents);
        File target = newDir("out7");

        ArchiveExtractVO result = ArchiveExtractSupport.extract(
                archive, "多.zip", "archive/2026/12", target);

        assertEquals(ArchiveExtractSupport.MAX_ENTRIES, result.getTotal(),
                "超过上限的条目不再解，避免一次塞进几千个文件");
    }

    @Test
    void helpersRecogniseArchiveAndNeutraliseNames() {
        assertTrue(ArchiveExtractSupport.isArchive("a.zip"));
        assertTrue(ArchiveExtractSupport.isArchive("A.RAR"));
        assertTrue(ArchiveExtractSupport.isArchive("x.7z"));
        assertFalse(ArchiveExtractSupport.isArchive("a.pdf"));
        assertFalse(ArchiveExtractSupport.isArchive("noext"));
        assertFalse(ArchiveExtractSupport.isArchive(null));

        // 条目名 → 显示名：去目录、换非法字符、去尾部点与空格
        assertEquals("a.pdf", ArchiveExtractSupport.displayNameOf("../../a.pdf"));
        assertEquals("a.pdf", ArchiveExtractSupport.displayNameOf("C:\\windows\\a.pdf"));
        assertEquals("a_b.pdf", ArchiveExtractSupport.displayNameOf("x/a:b.pdf"));
        assertEquals("a.pdf", ArchiveExtractSupport.displayNameOf("a.pdf..."));
        assertNotNull(ArchiveExtractSupport.displayNameOf("a.pdf"));
        assertEquals(null, ArchiveExtractSupport.displayNameOf("../"));
    }

    // ==================================================================
    // 造包工具
    // ==================================================================

    private File zipOf(String name, Charset charset, String[] entryNames, byte[][] contents)
            throws Exception {
        File file = new File(tempDir.toFile(), name);
        try (ZipOutputStream zos = new ZipOutputStream(new FileOutputStream(file), charset)) {
            for (int i = 0; i < entryNames.length; i++) {
                zos.putNextEntry(new ZipEntry(entryNames[i]));
                zos.write(contents[i]);
                zos.closeEntry();
            }
        }
        return file;
    }

    /** 7z 用 LZMA2（与 WinRAR / 7-Zip 默认一致），顺带验证 xz 依赖在不在 */
    private File sevenZOf(String name, String[] entryNames, byte[][] contents) throws Exception {
        File file = new File(tempDir.toFile(), name);
        SevenZOutputFile out = new SevenZOutputFile(file);
        out.setContentCompression(SevenZMethod.LZMA2);
        for (int i = 0; i < entryNames.length; i++) {
            SevenZArchiveEntry entry = new SevenZArchiveEntry();
            entry.setName(entryNames[i]);
            entry.setSize(contents[i].length);
            entry.setHasStream(true);
            out.putArchiveEntry(entry);
            out.write(contents[i]);
            out.closeArchiveEntry();
        }
        out.finish();
        out.close();
        return file;
    }

    private File newDir(String name) {
        File dir = new File(tempDir.toFile(), name);
        assertTrue(dir.mkdirs() || dir.isDirectory());
        return dir;
    }

    private byte[] bytes(String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }

    /** 目标目录里有没有「以该前缀开头」的文件（文件名带毫秒后缀，不能直接按全名找） */
    private boolean containsPrefix(File dir, String prefix) {
        File[] files = dir.listFiles();
        if (files == null) {
            return false;
        }
        for (File file : files) {
            if (file.getName().startsWith(prefix)) {
                return true;
            }
        }
        return false;
    }
}
