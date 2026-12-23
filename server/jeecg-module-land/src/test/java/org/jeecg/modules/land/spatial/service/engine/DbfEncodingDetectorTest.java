package org.jeecg.modules.land.spatial.service.engine;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.io.ByteArrayOutputStream;
import java.nio.charset.Charset;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import static org.junit.jupiter.api.Assertions.assertEquals;

/** 用真实 DBF 结构覆盖二进制表头、字段边界和采样边界。 */
class DbfEncodingDetectorTest {
    @TempDir
    Path directory;

    private Path dbf(String charset, String text, int records, boolean deleted, boolean binary) throws Exception {
        byte[] value = text.getBytes(Charset.forName(charset));
        int headerSize = 33 + 32 * (binary ? 2 : 1);
        int recordSize = 1 + value.length + (binary ? 8 : 0);
        byte[] header = new byte[headerSize];
        header[0] = 3;
        for (int i = 0; i < 4; i++) header[4 + i] = (byte) (records >>> (i * 8));
        header[8] = (byte) headerSize;
        header[9] = (byte) (headerSize >>> 8);
        header[10] = (byte) recordSize;
        header[11] = (byte) (recordSize >>> 8);
        header[29] = (byte) 0xFF;
        header[32] = 'M';
        header[43] = 'C';
        header[48] = (byte) value.length;
        if (binary) {
            header[64] = 'B';
            header[75] = 'B';
            header[80] = 8;
        }
        header[headerSize - 1] = 0x0D;
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        output.write(header);
        for (int i = 0; i < records; i++) {
            output.write(deleted ? '*' : ' ');
            output.write(value);
            if (binary) output.write(new byte[] { (byte) 0xFF, 0, 1, 2, 3, 4, 5, 6 });
        }
        output.write(0x1A);
        Path path = directory.resolve("sample-" + System.nanoTime() + ".dbf");
        Files.write(path, output.toByteArray());
        return path;
    }

    @Test
    void utf8TextIgnoresBinaryHeaderAndFields() throws Exception {
        assertEquals("UTF-8", DbfEncodingDetector.detect(dbf("UTF-8", "天津宗地信息", 1, false, true).toFile(), "GBK"));
    }

    @Test
    void gbkTextIgnoresBinaryHeaderAndFields() throws Exception {
        assertEquals("GBK", DbfEncodingDetector.detect(dbf("GBK", "天津宗地信息", 1, false, true).toFile(), "UTF-8"));
    }

    @Test
    void samplingDoesNotCutUtf8Characters() throws Exception {
        assertEquals("UTF-8", DbfEncodingDetector.detect(dbf("UTF-8", "天津宗地", 180000, false, false).toFile(), "GBK"));
    }

    @Test
    void deletedRecordsProvideNoEncodingEvidence() throws Exception {
        assertEquals("UTF-16", DbfEncodingDetector.detect(dbf("GBK", "天津宗地信息", 1, true, false).toFile(), "UTF-16"));
    }

    @Test
    void asciiTextIsValidUtf8() throws Exception {
        assertEquals("UTF-8", DbfEncodingDetector.detect(dbf("UTF-8", "LAND-001", 1, false, true).toFile(), "GBK"));
    }

    @Test
    void malformedAndMissingFilesUseFallback() throws Exception {
        Path invalid = directory.resolve("invalid.dbf");
        byte[] bytes = new byte[64];
        Arrays.fill(bytes, (byte) 0xFF);
        Files.write(invalid, bytes);
        assertEquals("GBK", DbfEncodingDetector.detect(invalid.toFile(), "GBK"));
        assertEquals("GBK", DbfEncodingDetector.detect(directory.resolve("missing.dbf").toFile(), "GBK"));
    }
}
