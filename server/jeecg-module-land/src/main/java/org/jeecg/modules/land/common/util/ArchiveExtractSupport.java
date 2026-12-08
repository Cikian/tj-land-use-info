package org.jeecg.modules.land.common.util;

import com.github.junrar.Archive;
import com.github.junrar.rarfile.FileHeader;
import org.apache.commons.compress.archivers.sevenz.SevenZArchiveEntry;
import org.apache.commons.compress.archivers.sevenz.SevenZFile;
import org.apache.commons.lang.StringUtils;
import org.jeecg.common.exception.JeecgBootException;
import org.jeecg.modules.land.common.vo.ArchiveExtractVO;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipException;
import java.util.zip.ZipFile;

/**
 * 压缩包解压：把 zip / 7z / rar 里的文件**拉平**展开到同一分类目录下。
 *
 * <p><b>为什么这件事只能在后端做</b>：浏览器能解 zip，但解不了 7z / rar；
 * 而「上传压缩包后按分类展开」是业务提的需求，不能只在一种格式上生效。
 *
 * <p><b>★ 这是唯一一处「服务端主动解压用户上传的压缩包」</b>。
 * 2026-11 的系统测试曾明确「压缩包按普通文件保存，服务端不解压」
 * （《业务相关问题整改清单1118》P2-12），理由是路径穿越与恶意压缩包；
 * 2026-12-03 业务要求「上传时可选择解压到对应分类」，于是把那份顾虑
 * 逐条做成了下面这些守卫——**不要删掉任何一条**：
 * <ol>
 *   <li><b>条目名不参与路径拼接</b>：条目名只取最后一段当显示名，
 *       落盘文件名一律重新生成（{@code 名称_毫秒} + 批内序号），
 *       所以 {@code ../../etc/passwd} 这类条目名不会变成任何磁盘路径
 *       （见 {@link #displayNameOf}）；</li>
 *   <li><b>危险扩展名一律不解</b>（jsp/php/exe/bat… 见 {@link #FORBIDDEN_EXTS}），
 *       其余按上传白名单过滤（{@link #ALLOWED_EXTS}）；不在白名单的条目记进
 *       skipped 并在前端如实提示，不静默丢弃；</li>
 *   <li><b>数量与体积上限</b>（{@link #MAX_ENTRIES} / {@link #MAX_ENTRY_BYTES} /
 *       {@link #MAX_TOTAL_BYTES}）：条目声明的尺寸先判、写出过程再累计判，
 *       两道一起拦 zip bomb；</li>
 *   <li><b>不递归解压</b>：压缩包里再套压缩包，只把内层包当普通文件展开，
 *       避免「套娃炸弹」；</li>
 *   <li><b>串行写出</b>：不并发解压，进度与失败原因都可解释。</li>
 * </ol>
 *
 * <p><b>★ 三种格式各自的实现与坑</b>：
 * <ul>
 *   <li><b>zip</b>：JDK 自带 {@link ZipFile}，不引依赖。
 *       <b>必须处理 GBK</b>：Windows 资源管理器 / 老 WinRAR 打的 zip，
 *       中文名是 GBK 且不写 UTF-8 标记位，按 UTF-8 读会抛
 *       {@code IllegalArgumentException: Input length = 1} 或读出 U+FFFD；
 *       所以先用 UTF-8 过一遍，出错或出现替换字符就换 GBK 重开（见 {@link #readZip}）。</li>
 *   <li><b>7z</b>：commons-compress 的 {@link SevenZFile}。LZMA2 解码**依赖 xz**
 *       （pom 已显式引入），缺了会抛「不支持的编码方式」。</li>
 *   <li><b>rar</b>：junrar（纯 Java），<b>只支持 RAR4</b>；RAR5 会抛
 *       {@code UnsupportedRarV5Exception}。业务口径（2026-12-03 确认）：
 *       <b>RAR5 依然允许按普通文件上传</b>，只有勾选「解压」时才提示改用 zip / 7z。</li>
 * </ul>
 *
 * <p>本类不碰数据库、不碰 Spring：入参是「磁盘上一个压缩包 + 一个落盘目录」，
 * 出参是「解出了哪些文件、跳过了哪些、为什么」。挂到哪个业务、归到哪个分类由调用方决定。
 */
public final class ArchiveExtractSupport {

    private static final Logger log = LoggerFactory.getLogger(ArchiveExtractSupport.class);

    /** 支持解压的扩展名（小写，不含点） */
    public static final List<String> ARCHIVE_EXTS = Collections.unmodifiableList(
            Arrays.asList("zip", "rar", "7z"));

    /**
     * 解出文件的扩展名白名单。
     *
     * <p>★ 与两个前端的 {@code ALLOWED_EXT}（管理端 AttachmentUploadModal / ArchiveFileTable、
     * 大屏 data/constants.js）同一个口径：解压是「绕过上传选择器」的第二条入库通道，
     * 白名单必须与原通道一致，否则会出现「单独上传不行、塞进 zip 就能进库」。
     * 三处改一处必须三处一起改。
     */
    public static final Set<String> ALLOWED_EXTS = Collections.unmodifiableSet(new HashSet<>(Arrays.asList(
            "gif", "jpg", "jpeg", "png", "bmp", "webp",
            "doc", "docx", "xls", "xlsx", "ppt", "pptx", "pdf", "txt", "xml", "md", "csv", "ofd",
            "wps", "wpt", "et", "ett", "dps", "dpt",
            "rar", "zip", "7z",
            "dwg", "dxf", "shp", "dbf", "shx", "prj", "kml", "kmz",
            "mp4", "avi", "mov", "wmv"
    )));

    /**
     * 无论如何都不解出的扩展名。
     *
     * <p>比 jeecg 上传接口的 {@code FileTypeFilter}（只挡 jsp/php）更严：
     * 上传通道至少经过浏览器选择器与 MIME 检查，而解压是纯服务端行为，
     * 一个带 webshell 的压缩包是最省事的上传路径。宁可少解，不可错解。
     */
    private static final Set<String> FORBIDDEN_EXTS = Collections.unmodifiableSet(new HashSet<>(Arrays.asList(
            "jsp", "jspx", "jspf", "php", "php3", "php4", "php5", "phtml",
            "exe", "com", "bat", "cmd", "ps1", "sh", "vbs", "js",
            "jar", "class", "dll", "so", "msi", "scr"
    )));

    /** 单次最多解出多少个文件：与前端「单次最多 300 个文件」同一口径 */
    public static final int MAX_ENTRIES = 300;
    /** 单个解出文件的大小上限（200MB，与上传接口的单文件上限一致） */
    public static final long MAX_ENTRY_BYTES = 200L * 1024 * 1024;
    /** 单次解压的**总**解出体积上限：拦 zip bomb 的第二道闸 */
    public static final long MAX_TOTAL_BYTES = 1024L * 1024 * 1024;

    /** 系统垃圾文件（macOS / Windows 打包时一定会混进来） */
    private static final Set<String> JUNK_NAMES = Collections.unmodifiableSet(new HashSet<>(Arrays.asList(
            ".ds_store", "thumbs.db", "desktop.ini"
    )));

    private ArchiveExtractSupport() {
    }

    // ==================================================================
    // 对外入口
    // ==================================================================

    /** 文件名（或扩展名）是不是可解压的压缩包 */
    public static boolean isArchive(String fileNameOrExt) {
        String ext = extOf(fileNameOrExt);
        return ext != null && ARCHIVE_EXTS.contains(ext);
    }

    /**
     * 解压一个压缩包到 {@code targetDir}：文件名拉平、重名自动加序号。
     *
     * @param archiveFile 磁盘上的压缩包（调用方已校验过「落在上传根目录内」）
     * @param archiveName 压缩包原始文件名（只用于结果回显与日志）
     * @param relativeDir 相对上传根目录的落盘子目录，如 {@code facility/attachment/2026/12}；
     *                    仅用于拼返回的 storePath（不带前导斜杠，由调用方保证已归一）
     * @param targetDir   实际落盘目录（{@code uploadRoot/relativeDir}）
     * @return 解出清单 + 跳过清单；一个都没解出时 {@code files} 为空
     *         （调用方据此决定「保留压缩包本身」而不是把它丢掉）
     * @throws JeecgBootException 格式不支持 / 损坏 / 超出上限 / RAR5 等「整包不可解」的情况
     */
    public static ArchiveExtractVO extract(File archiveFile, String archiveName,
                                           String relativeDir, File targetDir) {
        if (archiveFile == null || !archiveFile.isFile()) {
            throw new JeecgBootException("压缩包文件不存在或已被清理，请重新上传");
        }
        String ext = extOf(StringUtils.defaultIfBlank(archiveName, archiveFile.getName()));
        if (ext == null || !ARCHIVE_EXTS.contains(ext)) {
            throw new JeecgBootException("不是可解压的压缩包（仅支持 zip / rar / 7z）");
        }
        if (!targetDir.exists() && !targetDir.mkdirs() && !targetDir.isDirectory()) {
            throw new JeecgBootException("解压目录创建失败，请检查上传目录权限：" + targetDir.getAbsolutePath());
        }

        ArchiveExtractVO result = new ArchiveExtractVO()
                .setFormat(ext)
                .setArchiveName(archiveName)
                .setFiles(new ArrayList<ArchiveExtractVO.FileItem>())
                .setSkipped(new ArrayList<ArchiveExtractVO.SkippedItem>());
        Writer writer = new Writer(targetDir, relativeDir, result);

        if ("zip".equals(ext)) {
            readZip(archiveFile, writer);
        } else if ("7z".equals(ext)) {
            readSevenZ(archiveFile, writer);
        } else {
            readRar(archiveFile, writer);
        }

        result.setTotal(result.getFiles().size());
        result.setSkippedCount(result.getSkipped().size());
        log.info("压缩包解压完成：archive={}, 格式={}, 解出 {} 个, 跳过 {} 个, 落盘目录={}",
                archiveName, ext, result.getTotal(), result.getSkippedCount(),
                targetDir.getAbsolutePath());
        return result;
    }

    // ==================================================================
    // 各格式的读取
    // ==================================================================

    /**
     * zip：先按 UTF-8 读，失败或出现替换字符再按 GBK 读。
     *
     * <p>★ 为什么不能只指定一种：同一批压缩包里既有现代工具打的 UTF-8 zip、
     * 也有 Windows 资源管理器 / 老 WinRAR 打的 GBK zip，而且 GBK 包通常**不写**
     * UTF-8 标志位，JDK 就按给定字符集硬解：按 UTF-8 解 GBK 中文名会得到 U+FFFD
     * 或直接抛 {@code IllegalArgumentException}（新 JDK 抛 {@code ZipException}），按 GBK 解 UTF-8 中文名会变乱码。
     * 所以只能「试一遍、验一遍」。
     */
    private static void readZip(File archiveFile, Writer writer) {
        try {
            if (tryReadZip(archiveFile, writer, StandardCharsets.UTF_8)) {
                return;
            }
            log.debug("zip 条目名不是合法 UTF-8，改用 GBK 重读：{}", archiveFile.getName());
        } catch (IllegalArgumentException | ZipException e) {
            // 字符集猜错时 JDK 抛的就是这两种，**都算「换 GBK 再试一次」的信号**：
            // 老 JDK 在解码条目名时抛 IllegalArgumentException；
            // JDK 11.0.19+ 把校验提前到了开包阶段（ZipFile$Source.checkUTF8 → initCEN），
            // GBK 字节过 UTF-8 校验直接抛 ZipException("invalid CEN header (bad entry name)")。
            // 2026-12-08 实测：漏掉 ZipException 这一支，GBK zip 会被当成「包已损坏」直接报错，
            // Windows 资源管理器打的 zip 全解不出来（回归用例 extractGbkNamedZipFallsBackToGbk）。
            log.debug("zip 以 UTF-8 读取失败，改用 GBK 重试：{}（{}）",
                    archiveFile.getName(), e.getMessage());
        } catch (JeecgBootException e) {
            // 超出上限 / 中止这类「已经说明清楚原因」的失败不要包一层通用文案
            throw e;
        } catch (Exception e) {
            log.warn("zip 解压失败：file={}, 原因={}", archiveFile.getName(), rootMessage(e));
            throw new JeecgBootException("压缩包无法解析（" + rootMessage(e) + "），"
                    + "可能已损坏、加密或不是标准 zip 文件");
        }
        try {
            writer.resetPartialState();
            if (!tryReadZip(archiveFile, writer, Charset.forName("GBK"))) {
                throw new JeecgBootException("压缩包无法解析，可能已损坏或不是标准 zip 文件");
            }
        } catch (JeecgBootException e) {
            throw e;
        } catch (Exception e) {
            log.warn("zip 解压失败（GBK 重试）：file={}, 原因={}", archiveFile.getName(), rootMessage(e));
            throw new JeecgBootException("压缩包无法解析（" + rootMessage(e) + "），"
                    + "可能已损坏、加密或不是标准 zip 文件");
        }
    }

    /**
     * 用指定字符集读一遍 zip。
     *
     * @return true = 这一遍读成功；false = 字符集猜错（条目名出现 U+FFFD），需要换一个重试
     */
    private static boolean tryReadZip(File archiveFile, Writer writer, Charset charset) throws Exception {
        try (ZipFile zipFile = new ZipFile(archiveFile, charset)) {
            List<ZipEntry> entries = new ArrayList<>();
            java.util.Enumeration<? extends ZipEntry> enumeration = zipFile.entries();
            while (enumeration.hasMoreElements()) {
                entries.add(enumeration.nextElement());
            }
            // 字符集判定必须先把名字都解出来：ZipFile 的条目名解码是惰性的，
            // 真正的失败发生在遍历时，所以这一段不能省
            for (ZipEntry entry : entries) {
                String name = entry.getName();
                if (name != null && name.indexOf('\uFFFD') >= 0) {
                    return false;
                }
            }
            for (final ZipEntry entry : entries) {
                if (entry.isDirectory()) {
                    continue;
                }
                String displayName = writer.accept(displayNameOf(entry.getName()));
                if (displayName == null) {
                    if (writer.isCapacityReached()) {
                        break;
                    }
                    continue;
                }
                writer.write(displayName, entry.getSize(), new EntrySource() {
                    @Override
                    public void copyTo(OutputStream os) throws Exception {
                        try (InputStream in = zipFile.getInputStream(entry)) {
                            pump(in, os);
                        }
                    }
                });
            }
            return true;
        }
    }

    /** 7z：commons-compress；LZMA2 需要 xz 在 classpath 上 */
    private static void readSevenZ(File archiveFile, final Writer writer) {
        SevenZFile sevenZ = null;
        try {
            sevenZ = new SevenZFile(archiveFile);
            final SevenZFile source = sevenZ;
            SevenZArchiveEntry entry;
            while ((entry = sevenZ.getNextEntry()) != null) {
                if (entry.isDirectory()) {
                    continue;
                }
                String displayName = writer.accept(displayNameOf(entry.getName()));
                if (displayName == null) {
                    if (writer.isCapacityReached()) {
                        break;
                    }
                    continue;
                }
                writer.write(displayName, entry.getSize(), new EntrySource() {
                    @Override
                    public void copyTo(OutputStream os) throws Exception {
                        // 1.19 的 SevenZFile 本身是「当前条目」的流：必须写完一个再取下一个，
                        // 调用顺序由 readSevenZ 的 while 保证
                        pump(new InputStream() {
                            @Override
                            public int read() throws IOException {
                                byte[] one = new byte[1];
                                int n = source.read(one, 0, 1);
                                return n == -1 ? -1 : (one[0] & 0xff);
                            }

                            @Override
                            public int read(byte[] b, int off, int len) throws IOException {
                                return source.read(b, off, len);
                            }
                        }, os);
                    }
                });
            }
        } catch (JeecgBootException e) {
            throw e;
        } catch (Exception e) {
            log.warn("7z 解压失败：file={}, 原因={}", archiveFile.getName(), rootMessage(e));
            throw new JeecgBootException("压缩包无法解析（" + rootMessage(e) + "），"
                    + "可能已损坏或使用了不支持的 7z 编码方式");
        } finally {
            closeQuietly(sevenZ, archiveFile.getName());
        }
    }

    /** rar：junrar（纯 Java），只支持 RAR4；RAR5 给出可执行的替代方案 */
    private static void readRar(File archiveFile, Writer writer) {
        Archive archive = null;
        try {
            archive = new Archive(archiveFile);
            final Archive source = archive;
            List<FileHeader> headers = archive.getFileHeaders();
            if (headers == null) {
                headers = Collections.emptyList();
            }
            for (final FileHeader header : headers) {
                if (header.isDirectory()) {
                    continue;
                }
                String displayName = writer.accept(displayNameOf(header.getFileName()));
                if (displayName == null) {
                    if (writer.isCapacityReached()) {
                        break;
                    }
                    continue;
                }
                writer.write(displayName, header.getFullUnpackSize(), new EntrySource() {
                    @Override
                    public void copyTo(OutputStream os) throws Exception {
                        // junrar 只有「写到输出流」这一种 API，异常会自然抛回当前线程
                        source.extractFile(header, os);
                    }
                });
            }
        } catch (JeecgBootException e) {
            throw e;
        } catch (Exception e) {
            log.warn("rar 解压失败：file={}, 异常={}, 原因={}",
                    archiveFile.getName(), e.getClass().getSimpleName(), rootMessage(e));
            if (isRar5(e)) {
                // ★ 业务口径：RAR5 不影响上传，只影响解压 —— 提示里必须给出可执行的替代方案
                throw new JeecgBootException("该 RAR 是 RAR5 格式（WinRAR 5 及以上默认格式），"
                        + "当前仅支持解压 RAR4；可重新压缩为 zip 或 7z 后再上传解压，"
                        + "或取消勾选「解压压缩包」按原样保存");
            }
            throw new JeecgBootException("压缩包无法解析（" + rootMessage(e)
                    + "），可能已损坏、加密或不是标准 rar 文件");
        } finally {
            if (archive != null) {
                try {
                    archive.close();
                } catch (Exception e) {
                    log.debug("关闭 rar 压缩包失败（忽略）：{}", e.getMessage());
                }
            }
        }
    }

    // ==================================================================
    // 落盘
    // ==================================================================

    /** 一个条目的内容来源（三种格式各自的读法，统一成「往输出流里写」） */
    private interface EntrySource {
        void copyTo(OutputStream os) throws Exception;
    }

    /**
     * 判定 + 落盘 + 记录。
     *
     * <p>文件名规则：显示名（拉平后的最后一段）+ {@code _毫秒}（+ 批内序号），
     * 与 jeecg 上传接口 {@code uploadLocal} 的命名风格一致 —— 解压出来的文件
     * 和用户单独上传的文件在磁盘上看起来没有区别，运维按目录翻找时不会疑惑。
     */
    private static final class Writer {
        private static final String CAPACITY_REASON =
                "超过单次最多解压 " + MAX_ENTRIES + " 个文件的限制，其后的条目未处理";

        private final File targetDir;
        private final String relativeDir;
        private final ArchiveExtractVO result;
        /** 已用过的显示名（小写）：同一压缩包里不同子目录的同名文件拉平后会撞在一起 */
        private final Set<String> usedNames = new HashSet<>();
        private long totalBytes = 0L;
        private int seq = 0;
        private boolean capacityReached = false;

        Writer(File targetDir, String relativeDir, ArchiveExtractVO result) {
            this.targetDir = targetDir;
            this.relativeDir = relativeDir == null ? "" : relativeDir;
            this.result = result;
        }

        boolean isCapacityReached() {
            return capacityReached;
        }

        /**
         * 换字符集重读之前把上一遍的痕迹清掉：记录清空、**已经写出的半截文件也删掉**
         * （否则它们会变成没有任何记录能指向的孤儿文件）。
         */
        void resetPartialState() {
            for (ArchiveExtractVO.FileItem item : result.getFiles()) {
                deleteQuietly(item.getStorePath());
            }
            result.getFiles().clear();
            result.getSkipped().clear();
            usedNames.clear();
            totalBytes = 0L;
            seq = 0;
            capacityReached = false;
        }

        private void deleteQuietly(String storePath) {
            if (StringUtils.isBlank(storePath)) {
                return;
            }
            String name = storePath.substring(storePath.lastIndexOf('/') + 1);
            File file = new File(targetDir, name);
            if (!file.delete() && file.exists()) {
                log.warn("清理未完成的解压文件失败（可人工删除）：{}", file.getAbsolutePath());
            }
        }

        /**
         * 判定这个条目能不能解。
         *
         * @param displayName 已拉平的显示名
         * @return 可以解时返回该显示名（后续必须紧跟一次 {@link #write}）；
         *         不能解时返回 null（已记入跳过清单，或已达数量上限）
         */
        String accept(String displayName) {
            if (result.getFiles().size() + result.getSkipped().size() >= MAX_ENTRIES) {
                capacityReached = true;
                return null;
            }
            if (StringUtils.isBlank(displayName)) {
                skip("（未命名）", "文件名为空或全为非法字符");
                return null;
            }
            if (isJunk(displayName)) {
                skip(displayName, "系统临时文件，已忽略");
                return null;
            }
            String ext = extOf(displayName);
            if (ext == null) {
                skip(displayName, "没有扩展名，无法判断文件类型");
                return null;
            }
            if (FORBIDDEN_EXTS.contains(ext)) {
                skip(displayName, "不允许的文件类型（" + ext + "）");
                return null;
            }
            if (!ALLOWED_EXTS.contains(ext)) {
                skip(displayName, "不支持的文件类型（" + ext + "）");
                return null;
            }
            return displayName;
        }

        private void skip(String displayName, String reason) {
            result.getSkipped().add(new ArchiveExtractVO.SkippedItem()
                    .setName(StringUtils.defaultIfBlank(displayName, "（未命名）"))
                    .setReason(reason));
        }

        /**
         * 落盘一个条目。
         *
         * @param displayName 显示名（重名在这里加序号）
         * @param declaredSize 条目声明的大小（未知为 -1；只用于提前拦超限与回显）
         * @param source     内容来源
         */
        void write(String displayName, long declaredSize, EntrySource source) throws Exception {
            if (declaredSize > MAX_ENTRY_BYTES) {
                skip(displayName, "超过单文件 " + (MAX_ENTRY_BYTES / 1024 / 1024) + "MB 的限制");
                return;
            }
            if (declaredSize > 0 && totalBytes + declaredSize > MAX_TOTAL_BYTES) {
                skip(displayName, "超过单次解压总量 " + (MAX_TOTAL_BYTES / 1024 / 1024) + "MB 的限制");
                return;
            }
            String uniqueName = uniqueName(displayName);
            usedNames.add(uniqueName.toLowerCase(Locale.ROOT));
            String storedName = storedName(uniqueName);
            File out = new File(targetDir, storedName);
            LimitedOutputStream counting = new LimitedOutputStream(new FileOutputStream(out));
            long written;
            try (OutputStream os = counting) {
                source.copyTo(os);
                written = counting.count();
            } catch (Exception e) {
                // 写了一半的文件不能留：它会变成一条没有附件记录的孤儿文件，
                // 用户下次看到「目录里有半截文件」却没有任何记录能删掉它
                out.delete();
                throw e;
            }
            result.getFiles().add(new ArchiveExtractVO.FileItem()
                    .setFileName(uniqueName)
                    .setFileExt(extOf(uniqueName))
                    .setFileSize(written > 0 ? written : Math.max(declaredSize, 0L))
                    .setStorePath(storePathOf(storedName)));
        }

        /** 落盘文件名：与 jeecg 上传接口同款「原名_毫秒扩展名」，再拼批内序号防同毫秒 */
        private String storedName(String displayName) {
            int dot = displayName.lastIndexOf('.');
            String base = dot > 0 ? displayName.substring(0, dot) : displayName;
            String ext = dot > 0 ? displayName.substring(dot) : "";
            String stamp = String.valueOf(System.currentTimeMillis());
            if (seq++ > 0) {
                stamp = stamp + "_" + seq;
            }
            return base + "_" + stamp + ext;
        }

        private String storePathOf(String storedName) {
            return StringUtils.isBlank(relativeDir) ? storedName : relativeDir + "/" + storedName;
        }

        /**
         * 批内重名加序号：{@code 报告.pdf} → {@code 报告(2).pdf}。
         *
         * <p>压缩包同一目录不允许重名，但**拉平之后不同子目录的 {@code 报告.pdf}
         * 会撞在一起**（这是「按分类拉平」的代价，业务已确认接受拉平）。
         * 不处理的话两条附件显示成同名，用户根本分不清哪条是哪条。
         */
        private String uniqueName(String displayName) {
            if (!usedNames.contains(displayName.toLowerCase(Locale.ROOT))) {
                return displayName;
            }
            int dot = displayName.lastIndexOf('.');
            String base = dot > 0 ? displayName.substring(0, dot) : displayName;
            String ext = dot > 0 ? displayName.substring(dot) : "";
            for (int i = 2; i < 1000; i++) {
                String candidate = base + "(" + i + ")" + ext;
                if (!usedNames.contains(candidate.toLowerCase(Locale.ROOT))) {
                    return candidate;
                }
            }
            return base + "_" + System.nanoTime() + ext;
        }
    }

    /**
     * 边写边判上限的输出流。
     *
     * <p>★ 条目声明的尺寸可以撒谎（zip bomb 的常规手法），所以写出过程必须再判一次；
     * 命中上限直接抛 {@link JeecgBootException}，由 {@link Writer#write} 删掉半截文件。
     */
    private static final class LimitedOutputStream extends OutputStream {
        private final OutputStream target;
        private long count = 0L;
        private long total = 0L;

        LimitedOutputStream(OutputStream target) {
            this.target = target;
        }

        long count() {
            return count;
        }

        @Override
        public void write(int b) throws IOException {
            byte[] one = new byte[]{(byte) b};
            write(one, 0, 1);
        }

        @Override
        public void write(byte[] b, int off, int len) throws IOException {
            count += len;
            total += len;
            if (count > MAX_ENTRY_BYTES) {
                throw new JeecgBootException("压缩包内有文件解压后超过 "
                        + (MAX_ENTRY_BYTES / 1024 / 1024) + "MB，已中止解压");
            }
            if (total > MAX_TOTAL_BYTES) {
                throw new JeecgBootException("压缩包解压后总量超过 "
                        + (MAX_TOTAL_BYTES / 1024 / 1024) + "MB，已中止解压");
            }
            target.write(b, off, len);
        }

        @Override
        public void flush() throws IOException {
            target.flush();
        }

        @Override
        public void close() throws IOException {
            target.close();
        }
    }

    // ==================================================================
    // 小工具
    // ==================================================================

    /**
     * 条目名 → 显示名：只取最后一段，去掉路径与非法字符。
     *
     * <p>★ 这一步是路径穿越防线的**唯一**落点：无论条目名写成
     * {@code ../../x.pdf} 还是 {@code C:\windows\x.pdf}，到这里都只剩 {@code x.pdf}；
     * 落盘路径只由「目标目录 + 生成的文件名」拼出，不含任何用户可控的路径段。
     */
    static String displayNameOf(String entryName) {
        if (entryName == null) {
            return null;
        }
        String name = entryName.replace('\\', '/');
        int slash = name.lastIndexOf('/');
        if (slash >= 0) {
            name = name.substring(slash + 1);
        }
        StringBuilder sb = new StringBuilder(name.length());
        for (int i = 0; i < name.length(); i++) {
            char c = name.charAt(i);
            // 控制字符直接丢；Windows 文件名不允许的字符换成下划线
            if (c < 0x20 || c == 0x7f) {
                continue;
            }
            sb.append("<>:\"/\\|?*".indexOf(c) >= 0 ? '_' : c);
        }
        name = sb.toString().trim();
        // Windows 不允许文件名以「.」或空格结尾
        while (name.endsWith(".") || name.endsWith(" ")) {
            name = name.substring(0, name.length() - 1);
        }
        if (name.isEmpty()) {
            return null;
        }
        // 太长的名字在 Windows 上会直接写失败（260 字符路径限制），截断但保留扩展名
        if (name.length() > 120) {
            int dot = name.lastIndexOf('.');
            String ext = dot > 0 && name.length() - dot <= 10 ? name.substring(dot) : "";
            name = name.substring(0, 110) + ext;
        }
        return name;
    }

    /** 系统垃圾文件（macOS 的 {@code ._xxx} 资源分支与 Office 临时锁文件也在这里挡掉） */
    private static boolean isJunk(String displayName) {
        String lower = displayName.toLowerCase(Locale.ROOT);
        return JUNK_NAMES.contains(lower)
                || displayName.startsWith("~$")
                || displayName.startsWith("._");
    }

    /** 小写扩展名（不含点）；没有扩展名返回 null */
    static String extOf(String fileName) {
        if (StringUtils.isBlank(fileName)) {
            return null;
        }
        String trimmed = fileName.trim();
        int dot = trimmed.lastIndexOf('.');
        if (dot < 0 || dot == trimmed.length() - 1) {
            return null;
        }
        return trimmed.substring(dot + 1).toLowerCase(Locale.ROOT);
    }

    /** 缓冲拷贝（Java 8 没有 InputStream.transferTo） */
    private static void pump(InputStream in, OutputStream os) throws IOException {
        byte[] buffer = new byte[8192];
        int len;
        while ((len = in.read(buffer)) != -1) {
            os.write(buffer, 0, len);
        }
    }

    private static void closeQuietly(SevenZFile sevenZ, String archiveName) {
        if (sevenZ == null) {
            return;
        }
        try {
            sevenZ.close();
        } catch (Exception e) {
            log.debug("关闭 7z 压缩包失败（忽略）：file={}, 原因={}", archiveName, e.getMessage());
        }
    }

    /** 异常链最里层的信息（给用户看的文案里不要出现一长串类名） */
    private static String rootMessage(Throwable e) {
        Throwable current = e;
        while (current.getCause() != null && current.getCause() != current) {
            current = current.getCause();
        }
        String message = current.getMessage();
        return StringUtils.isBlank(message)
                ? current.getClass().getSimpleName()
                : StringUtils.left(message.trim(), 120);
    }

    /**
     * 异常链里有没有「RAR5 不支持」的痕迹。
     *
     * <p>junrar 对 RAR5 抛的是 {@code UnsupportedRarV5Exception}，但它在不同入口
     * （读头 / 建索引）可能被包一层 {@code RarException}，所以必须顺链看，不能只看最外层。
     */
    private static boolean isRar5(Throwable e) {
        Throwable current = e;
        int depth = 0;
        while (current != null && depth++ < 10) {
            if (StringUtils.containsIgnoreCase(current.getClass().getSimpleName(), "rar5")
                    || StringUtils.containsIgnoreCase(String.valueOf(current.getMessage()), "rar5")) {
                return true;
            }
            current = current.getCause() == current ? null : current.getCause();
        }
        return false;
    }
}
