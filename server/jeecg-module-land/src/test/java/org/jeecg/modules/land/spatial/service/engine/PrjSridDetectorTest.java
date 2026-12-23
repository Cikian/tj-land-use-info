package org.jeecg.modules.land.spatial.service.engine;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 用本项目地块/配套 SHP 的真实 .prj 覆盖：读取、名称、地方坐标系的 proj4、无 .prj。 */
class PrjSridDetectorTest {
    @TempDir
    Path directory;

    private static final String CGCS2000_117 = "PROJCS[\"CGCS2000_3_Degree_GK_CM_117E\",GEOGCS[\"GCS_China_Geodetic_Coordinate_System_2000\","
            + "DATUM[\"China_2000\",SPHEROID[\"CGCS2000\",6378137.0,298.257222101]],PRIMEM[\"Greenwich\",0.0],"
            + "UNIT[\"Degree\",0.0174532925199433]],PROJECTION[\"Transverse_Mercator\"],PARAMETER[\"False_Easting\",500000.0],"
            + "PARAMETER[\"False_Northing\",0.0],PARAMETER[\"Central_Meridian\",117.0],PARAMETER[\"Scale_Factor\",1.0],"
            + "PARAMETER[\"Latitude_Of_Origin\",0.0],UNIT[\"Meter\",1.0]]";

    private static final String TIANJIN2000 = "PROJCS[\"TIANJIN2000\",GEOGCS[\"GCS_China_Geodetic_Coordinate_System_2000\","
            + "DATUM[\"China_2000\",SPHEROID[\"CGCS2000\",6378137.0,298.257222101]],PRIMEM[\"Greenwich\",0.0],"
            + "UNIT[\"Degree\",0.0174532925199433]],PROJECTION[\"Transverse_Mercator\"],PARAMETER[\"False_Easting\",500000.0],"
            + "PARAMETER[\"False_Northing\",0.0],PARAMETER[\"Central_Meridian\",117.3019444444444],PARAMETER[\"Scale_Factor\",1.0],"
            + "PARAMETER[\"Latitude_Of_Origin\",0.0],UNIT[\"Meter\",1.0]]";

    private static final String WGS84 = "GEOGCS[\"GCS_WGS_1984\",DATUM[\"D_WGS_1984\",SPHEROID[\"WGS_1984\",6378137.0,298.257223563]],"
            + "PRIMEM[\"Greenwich\",0.0],UNIT[\"Degree\",0.0174532925199433]]";

    private PrjSridDetector.Result detect(String wkt, String prjName) throws Exception {
        Path shp = Files.createFile(directory.resolve("data.shp"));
        if (wkt != null) {
            Files.write(directory.resolve(prjName), wkt.getBytes(StandardCharsets.ISO_8859_1));
        }
        return PrjSridDetector.detect(shp.toFile());
    }

    /** 地块0922.prj：读得到、名称取 PROJCS 的名字、原文原样返回 */
    @Test
    void readsNameAndWkt() throws Exception {
        PrjSridDetector.Result r = detect(CGCS2000_117, "data.prj");
        assertTrue(r.found);
        assertEquals("CGCS2000_3_Degree_GK_CM_117E", r.name);
        assertEquals(CGCS2000_117, r.wkt);
    }

    /** 扩展名大小写不同的 .PRJ 也要认 */
    @Test
    void upperCasePrjExtension() throws Exception {
        assertTrue(detect(CGCS2000_117, "data.PRJ").found);
    }

    /** 地方坐标系（配套数据0922.prj）：按投影参数生成 proj4，供 spatial_ref_sys 登记 */
    @Test
    void tianjin2000Proj4() throws Exception {
        String proj4 = PrjSridDetector.proj4Of(detect(TIANJIN2000, "data.prj").wkt);
        assertTrue(proj4.contains("+proj=tmerc"));
        assertTrue(proj4.contains("+lon_0=117.3019444444444"));
        assertTrue(proj4.contains("+x_0=500000.0"));
        assertTrue(proj4.contains("+a=6378137.0 +rf=298.257222101"));
    }

    /** 纯经纬度（WGS84）：没有投影参数，不生成 proj4（库里登记 .prj 原文即可） */
    @Test
    void geographicHasNoProj4() throws Exception {
        assertEquals("", PrjSridDetector.proj4Of(detect(WGS84, "data.prj").wkt));
    }

    @Test
    void noPrjIsNone() throws Exception {
        assertFalse(detect(null, "data.prj").found);
        // 不是 shp 的文件取不到样点：返回 null 而不是抛异常
        assertNull(PrjSridDetector.samplePoint(directory.resolve("data.shp").toFile()));
    }
}
