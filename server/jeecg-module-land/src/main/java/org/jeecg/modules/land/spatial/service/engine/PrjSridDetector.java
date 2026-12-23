package org.jeecg.modules.land.spatial.service.engine;

import lombok.extern.slf4j.Slf4j;
import org.geotools.data.shapefile.ShapefileDataStore;
import org.geotools.data.simple.SimpleFeatureIterator;
import org.opengis.feature.simple.SimpleFeature;
import org.locationtech.jts.geom.Coordinate;
import org.locationtech.jts.geom.Geometry;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Savepoint;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * SHP 的 .prj 读取与坐标系判定（SHP 上传入库的坐标系来源）。
 *
 * <p>.prj 一律作为坐标系依据，不再让使用者选 SRID：
 * <ul>
 *   <li>{@link #detect}：读同名 .prj 原文与名称；</li>
 *   <li>{@link #samplePoint}：取 SHP 的一个真实坐标，作为判定标准坐标系的测试点；</li>
 *   <li>{@link #matchStandardSrid}：让**目标库自己的投影引擎**比对——同一个点按 .prj 的定义
 *       和按库里各标准坐标系分别转换，结果一致（误差 1 米内）的就是它。出图时的坐标转换
 *       也是这个引擎做的，前后一致；不手写「某中央经线 = 某编号」的对照
 *       （旧实现把 117° 写成 4547，而 4547 是 114° 带，整层图向西偏了 3°）；</li>
 *   <li>{@link #registerCustomSrid}：.prj 是地方坐标系（不在标准坐标系库里，如天津地方坐标
 *       「TIANJIN2000」，中央经线 117.3019°）时，把 .prj 原文登记成库内的自定义 SRID。</li>
 * </ul>
 */
@Slf4j
public final class PrjSridDetector {

    private PrjSridDetector() {
    }

    /** .prj 读取结果 */
    public static final class Result {
        /** .prj 存在且有内容 */
        public final boolean found;
        /** 坐标系名称（PROJCS / GEOGCS 后的第一个名字） */
        public final String name;
        /** .prj 原文（WKT），登记自定义坐标系时原样入库 */
        public final String wkt;

        private Result(boolean found, String name, String wkt) {
            this.found = found;
            this.name = name;
            this.wkt = wkt;
        }
    }

    /** 未找到 .prj */
    public static final Result NONE = new Result(false, "", "");

    /** 标准坐标系的判定误差（米）：椭球/基准不同的坐标系之间差几十米，1 米足以区分 */
    private static final double MATCH_TOLERANCE_METERS = 1.0;

    private static final Pattern NAME = Pattern.compile("^\\s*\\w+\\s*\\[\\s*\"([^\"]+)\"", Pattern.CASE_INSENSITIVE);

    private static final Pattern PARAM = Pattern.compile(
            "PARAMETER\\[\\s*\"(Central_Meridian|False_Easting|False_Northing|Scale_Factor|Latitude_Of_Origin)\"\\s*,\\s*([-+0-9.eE]+)",
            Pattern.CASE_INSENSITIVE);

    private static final Pattern SPHEROID = Pattern.compile(
            "SPHEROID\\s*\\[\\s*\"[^\"]*\"\\s*,\\s*([-+0-9.eE]+)\\s*,\\s*([-+0-9.eE]+)", Pattern.CASE_INSENSITIVE);

    /**
     * 读 shp 的同名 .prj。
     * @return .prj 不存在或为空时返回 {@link #NONE}；读取失败也返回 {@link #NONE}（不阻断导入）
     */
    public static Result detect(File shpFile) {
        File prj = sibling(shpFile, ".prj");
        if (prj == null) {
            return NONE;
        }
        try {
            // .prj 基本是 ASCII；个别 ArcGIS 中文版会写 GBK 注释，读不出也不影响坐标系的转换
            String wkt = new String(Files.readAllBytes(prj.toPath()), StandardCharsets.ISO_8859_1).trim();
            if (wkt.isEmpty()) {
                return NONE;
            }
            Matcher m = NAME.matcher(wkt);
            String name = m.find() ? m.group(1) : "";
            return new Result(true, name, wkt);
        } catch (Exception e) {
            log.warn("[prj] 读取 .prj 失败：{}", e.getMessage());
            return NONE;
        }
    }

    /**
     * 取 SHP 的一个真实坐标（第一个有几何的要素的第一个顶点）。
     * PostGIS 比对标准坐标系时用它作测试点；读不到返回 null。
     */
    public static double[] samplePoint(File shpFile) {
        ShapefileDataStore store = null;
        try {
            store = new ShapefileDataStore(shpFile.toURI().toURL());
            SimpleFeatureIterator it = store.getFeatureSource().getFeatures().features();
            try {
                while (it.hasNext()) {
                    SimpleFeature feature = it.next();
                    Object value = feature.getDefaultGeometry();
                    if (value instanceof Geometry) {
                        Coordinate c = ((Geometry) value).getCoordinate();
                        if (c != null && Double.isFinite(c.x) && Double.isFinite(c.y)) {
                            return new double[]{c.x, c.y};
                        }
                    }
                }
            } finally {
                it.close();
            }
        } catch (Exception e) {
            log.warn("[prj] 读取 SHP 样点失败：{}", e.getMessage());
        } finally {
            if (store != null) {
                store.dispose();
            }
        }
        return null;
    }

    /**
     * 判定 .prj 对应的标准坐标系：样点按候选 SRID 转成经纬度、再按 .prj 原文投回平面坐标，
     * 与样点本身比较，偏差在 {@link #MATCH_TOLERANCE_METERS} 内的即为其坐标系。
     * 候选先按 .prj 的中央经线预筛（库里有几千个横轴墨卡托坐标系，逐个算太慢），
     * 再逐个比对——个别候选转换出错（点超出定义域等）不影响其它候选。
     *
     * @return EPSG 编号；对不上任何标准坐标系返回 null
     */
    public static Integer matchStandardSrid(Connection conn, String wkt, double[] sample) throws SQLException {
        Double centralMeridian = param(wkt, "central_meridian");
        boolean geographic = !wkt.toUpperCase(Locale.ROOT).contains("PROJCS");
        String candidates;
        if (geographic) {
            // 纯经纬度：国内常见的几个地理坐标系
            candidates = "srid IN (4326, 4490, 4610, 4214)";
        } else if (centralMeridian != null) {
            // 整数经线在 srtext 里可能写成 117、117.0、117.000000…，小数经线按原值匹配
            //（PostgreSQL 正则不支持 \Q…\E，小数点自己转义）
            String meridian = centralMeridian == Math.rint(centralMeridian)
                    ? String.valueOf((long) (double) centralMeridian) + "(\\.0*)?"
                    : new java.math.BigDecimal(String.valueOf(centralMeridian)).stripTrailingZeros().toPlainString()
                        .replace(".", "\\.");
            candidates = "srid > 2000 AND srid < 100000 AND srtext ~* "
                    + "('Central_Meridian\"\\s*,\\s*" + meridian + "\\s*\\]')";
        } else {
            return null; // 其它投影：不做猜测，按地方坐标系登记
        }
        String distance = "SELECT ST_Distance(ST_Transform(ST_Transform(ST_SetSRID(ST_MakePoint(?, ?), ?), 4326), ?), "
                + "ST_SetSRID(ST_MakePoint(?, ?), 0))";
        // 所有偏差在容差内的候选（有的坐标系数学上等价，如 6° 带与 3° 带的同中央经线版本）
        List<int[]> matches = new ArrayList<>();
        List<String> matchTexts = new ArrayList<>();
        double bestDistance = Double.MAX_VALUE;
        Integer best = null;
        // 调用方若在事务里，单个候选转换出错会让整个事务作废，
        // 所以每个候选前打一个保存点，出错就回滚到它
        boolean autocommit = conn.getAutoCommit();
        try (PreparedStatement ps = conn.prepareStatement("SELECT srid, srtext FROM spatial_ref_sys WHERE " + candidates);
             ResultSet rs = ps.executeQuery()) {
            try (PreparedStatement q = conn.prepareStatement(distance)) {
                q.setQueryTimeout(10);
                while (rs.next()) {
                    int srid = rs.getInt(1);
                    String srtext = rs.getString(2);
                    Savepoint savepoint = autocommit ? null : conn.setSavepoint();
                    try {
                        q.setDouble(1, sample[0]);
                        q.setDouble(2, sample[1]);
                        q.setInt(3, srid);
                        q.setString(4, wkt);
                        q.setDouble(5, sample[0]);
                        q.setDouble(6, sample[1]);
                        try (ResultSet r = q.executeQuery()) {
                            // 纯经纬度的 .prj 算出来是度（1 米 ≈ 0.00001°），投影坐标系是米
                            double tolerance = geographic ? MATCH_TOLERANCE_METERS / 111000.0 : MATCH_TOLERANCE_METERS;
                            if (r.next() && r.getObject(1) != null && r.getDouble(1) < tolerance) {
                                matches.add(new int[]{srid});
                                matchTexts.add(srtext == null ? "" : srtext);
                                if (r.getDouble(1) < bestDistance) {
                                    bestDistance = r.getDouble(1);
                                    best = srid;
                                }
                            }
                        }
                        if (savepoint != null) {
                            conn.releaseSavepoint(savepoint);
                        }
                    } catch (SQLException e) {
                        // 这个候选转换不了（点超出定义域等），换下一个
                        if (savepoint != null) {
                            try { conn.rollback(savepoint); } catch (SQLException ignored) { /* 连接已坏，后续候选自然失败 */ }
                        }
                    }
                }
            }
        }
        if (best == null) {
            log.info("[prj] 不与任何标准坐标系一致（最接近的 EPSG:{} 偏差 {} 米）", best, bestDistance);
            return null;
        }
        // 等价的候选里按「是否 3 度带」对齐 .prj 名称（如 6° 带与 3° 带的同中央经线版本数学上一样），
        // 再按名称用词的重合度取最像的（纯经纬度的 WGS84 / 北京 54 在 PROJ 里转换结果相同，只能靠名称区分）
        boolean threeDegree = THREE_DEGREE.matcher(wkt).find();
        Set<String> words = words(wkt);
        Integer aligned = null;
        int bestScore = -1;
        for (int i = 0; i < matches.size(); i++) {
            if (THREE_DEGREE_STEXT.matcher(matchTexts.get(i)).find() == threeDegree) {
                int score = 0;
                for (String word : words(matchTexts.get(i))) {
                    if (words.contains(word)) {
                        score++;
                    }
                }
                if (score > bestScore || (score == bestScore && aligned != null && matches.get(i)[0] < aligned)) {
                    bestScore = score;
                    aligned = matches.get(i)[0];
                }
            }
        }
        int chosen = aligned == null ? best : aligned;
        log.info("[prj] 与标准坐标系 EPSG:{} 一致（候选 {} 个，偏差 {} 米）", chosen, matches.size(), bestDistance);
        return chosen;
    }

    /** 通用词：每个坐标系定义里都有，不能用来区分 */
    private static final Set<String> GENERIC_WORDS = new HashSet<>(Arrays.asList(
            "GEOGCS", "PROJCS", "DATUM", "SPHEROID", "PRIMEM", "GREENWICH", "UNIT", "DEGREE", "METRE", "METER",
            "AUTHORITY", "EPSG", "TRANSVERSE", "MERCATOR", "GAUSS", "KRUGER", "PARAMETER", "PROJECTION"));

    /** 坐标系定义里的用词（按非字母数字拆分，去掉通用词和过短的词），大写 */
    private static Set<String> words(String definition) {
        Set<String> result = new HashSet<>();
        for (String word : definition.toUpperCase(Locale.ROOT).split("[^A-Z0-9]+")) {
            if (word.length() >= 3 && !GENERIC_WORDS.contains(word)) {
                result.add(word);
            }
        }
        return result;
    }

    /** .prj 名称里的「3 度带」字样：3-degree / 3_degree / 3度带 / GK3 等 */
    private static final Pattern THREE_DEGREE = Pattern.compile(
            "3[-_ ]?(DEGREE|度)|3\\s*度\\s*带", Pattern.CASE_INSENSITIVE);

    /** spatial_ref_sys 名称里的「3 度带」字样（EPSG 统一写作 3-degree） */
    private static final Pattern THREE_DEGREE_STEXT = Pattern.compile("3[- ]?DEGREE|3\\s*度", Pattern.CASE_INSENSITIVE);

    /**
     * 把地方坐标系的 .prj 原文登记进目标库的 spatial_ref_sys（已有的原样复用）。
     * SRID 取 100000 起的用户自定义段，由 .prj 原文哈希得到，同一个坐标系重复导入拿到同一个编号。
     * @return SRID；登记失败返回 0
     */
    public static int registerCustomSrid(Connection conn, Result prj) {
        String normalized = prj.wkt.replaceAll("\\s+", "").toUpperCase(Locale.ROOT);
        int base = 100000 + Math.floorMod(prj.wkt.hashCode(), 900000);
        String sql = "INSERT INTO spatial_ref_sys (srid, auth_name, auth_srid, srtext, proj4text) VALUES (?, 'CUSTOM', ?, ?, ?)";
        try (PreparedStatement find = conn.prepareStatement("SELECT srtext FROM spatial_ref_sys WHERE srid = ?");
             PreparedStatement insert = conn.prepareStatement(sql)) {
            for (int i = 0; i < 100; i++) {
                int srid = base + i;
                find.setInt(1, srid);
                try (ResultSet rs = find.executeQuery()) {
                    if (rs.next()) {
                        if (normalized.equals(String.valueOf(rs.getString(1)).replaceAll("\\s+", "")
                                .toUpperCase(Locale.ROOT))) {
                            return srid;
                        }
                        continue; // 编号被别的地方坐标系占用，顺延
                    }
                }
                insert.setInt(1, srid);
                insert.setInt(2, srid);
                insert.setString(3, prj.wkt);
                insert.setString(4, proj4Of(prj.wkt));
                insert.executeUpdate();
                log.info("[prj] 地方坐标系「{}」已登记为自定义 SRID {}", prj.name, srid);
                return srid;
            }
        } catch (SQLException e) {
            log.warn("[prj] 登记地方坐标系「{}」失败：{}", prj.name, e.getMessage());
        }
        return 0;
    }

    /**
     * 地方坐标系 → proj4。只支持国内数据最常见的高斯-克吕格（横轴墨卡托）投影；
     * 其它情况返回空串（库里登记 .prj 原文，PostGIS 也能按原文转换）。
     */
    public static String proj4Of(String wkt) {
        String upper = wkt.toUpperCase(Locale.ROOT);
        if (!upper.contains("TRANSVERSE_MERCATOR") && !upper.contains("GAUSS_KRUGER")) {
            return "";
        }
        Double centralMeridian = param(wkt, "central_meridian");
        if (centralMeridian == null) {
            return "";
        }
        Double falseEasting = param(wkt, "false_easting");
        Double falseNorthing = param(wkt, "false_northing");
        Double scale = param(wkt, "scale_factor");
        Double latitudeOfOrigin = param(wkt, "latitude_of_origin");
        Matcher spheroid = SPHEROID.matcher(wkt);
        String ellps = spheroid.find()
                ? String.format(Locale.ROOT, " +a=%s +rf=%s", spheroid.group(1), spheroid.group(2)) : "";
        return String.format(Locale.ROOT, "+proj=tmerc +lat_0=%s +lon_0=%s +k=%s +x_0=%s +y_0=%s%s +units=m +no_defs",
                latitudeOfOrigin == null ? "0" : latitudeOfOrigin, centralMeridian,
                scale == null ? "1" : scale,
                falseEasting == null ? "0" : falseEasting,
                falseNorthing == null ? "0" : falseNorthing, ellps);
    }

    /** 取 WKT 里 PARAMETER["name", value] 的值；没有返回 null */
    private static Double param(String wkt, String name) {
        Matcher m = PARAM.matcher(wkt);
        while (m.find()) {
            if (m.group(1).equalsIgnoreCase(name)) {
                return Double.parseDouble(m.group(2));
            }
        }
        return null;
    }

    /** 取 shp 的同名配套文件，不存在返回 null；扩展名大小写（.PRJ / .prj）都认 */
    static File sibling(File shpFile, String ext) {
        String name = shpFile.getName();
        int dot = name.lastIndexOf('.');
        String base = dot > 0 ? name.substring(0, dot) : name;
        File file = new File(shpFile.getParentFile(), base + ext.toLowerCase(Locale.ROOT));
        if (!file.isFile()) {
            file = new File(shpFile.getParentFile(), base + ext.toUpperCase(Locale.ROOT));
        }
        return file.isFile() ? file : null;
    }
}
