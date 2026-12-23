package org.jeecg.modules.land.spatial.service.engine;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Assumptions;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Savepoint;
import java.sql.Statement;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 在真实 PostGIS 上验证 .prj 的坐标系判定（登记类操作在事务里验证后回滚，不留数据）。
 * 需要本机 PG：-Dprj.test.jdbcUrl / -Dprj.test.username / -Dprj.test.password，没有时跳过。
 */
class PrjSridPostgisTest {
    private static final String URL = System.getProperty("prj.test.jdbcUrl", "jdbc:postgresql://127.0.0.1:5432/netzwk_jyxyd_ptsj");
    private static final String USER = System.getProperty("prj.test.username", "postgres");
    private static final String PWD = System.getProperty("prj.test.password", "123456");

    private static final String TIANJIN2000 = "PROJCS[\"TIANJIN2000\",GEOGCS[\"GCS_China_Geodetic_Coordinate_System_2000\","
            + "DATUM[\"China_2000\",SPHEROID[\"CGCS2000\",6378137.0,298.257222101]],PRIMEM[\"Greenwich\",0.0],"
            + "UNIT[\"Degree\",0.0174532925199433]],PROJECTION[\"Transverse_Mercator\"],PARAMETER[\"False_Easting\",500000.0],"
            + "PARAMETER[\"False_Northing\",0.0],PARAMETER[\"Central_Meridian\",117.3019444444444],PARAMETER[\"Scale_Factor\",1.0],"
            + "PARAMETER[\"Latitude_Of_Origin\",0.0],UNIT[\"Meter\",1.0]]";

    private static final String WGS84 = "GEOGCS[\"GCS_WGS_1984\",DATUM[\"D_WGS_1984\",SPHEROID[\"WGS_1984\",6378137.0,298.257223563]],"
            + "PRIMEM[\"Greenwich\",0.0],UNIT[\"Degree\",0.0174532925199433]]";

    @Test
    void realPrjFilesOnPostgis() throws Exception {
        Assumptions.assumeTrue(Files.exists(Paths.get("D:/项目/天津市经营性用地市政/数据/shp/地块/地块0922.prj")));
        try (Connection c = DriverManager.getConnection(URL, USER, PWD)) {
            c.setAutoCommit(false);
            Savepoint sp = c.setSavepoint();
            try {
                String land = new String(Files.readAllBytes(Paths.get("D:/项目/天津市经营性用地市政/数据/shp/地块/地块0922.prj")),
                        "ISO-8859-1").trim();
                // 地块：中央经线 117° 的 CGCS2000 → EPSG:4548（不是 4547）
                assertEquals(Integer.valueOf(4548), PrjSridDetector.matchStandardSrid(c, land, new double[]{478095.82, 4281184.90}));
                // 纯经纬度 → 4326
                assertEquals(Integer.valueOf(4326), PrjSridDetector.matchStandardSrid(c, WGS84, new double[]{117.2, 39.1}));
                // 天津地方坐标（117.3019°）不是标准坐标系
                assertNull(PrjSridDetector.matchStandardSrid(c, TIANJIN2000, new double[]{459875.76, 4299312.91}));
                // 登记后：同一点落到天津范围内，而不是按 117° 整解释时的位置
                PrjSridDetector.Result prj = PrjSridDetector.detect(Paths.get("D:/项目/天津市经营性用地市政/数据/shp/配套数据/配套数据0922.prj").toFile());
                int srid = PrjSridDetector.registerCustomSrid(c, prj);
                assertTrue(srid > 0);
                assertEquals(srid, PrjSridDetector.registerCustomSrid(c, prj), "重复登记应复用同一个 SRID");
                try (Statement st = c.createStatement(); ResultSet rs = st.executeQuery(
                        "SELECT ST_X(ST_Transform(ST_SetSRID(ST_MakePoint(459875.76, 4299312.91), " + srid + "), 4326)), "
                                + "ST_Y(ST_Transform(ST_SetSRID(ST_MakePoint(459875.76, 4299312.91), " + srid + "), 4326))")) {
                    rs.next();
                    assertTrue(rs.getDouble(1) > 116.7 && rs.getDouble(1) < 118.1, "经度 " + rs.getDouble(1));
                    assertTrue(rs.getDouble(2) > 38.5 && rs.getDouble(2) < 40.3, "纬度 " + rs.getDouble(2));
                }
            } finally {
                c.rollback();
            }
        }
    }
}
