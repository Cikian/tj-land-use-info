package org.jeecg.modules.land.spatial.service.engine;

import lombok.extern.slf4j.Slf4j;

import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/** DBF 编码探测，只使用完整的字符字段，跳过二进制头、非文本字段及删除记录。 */
@Slf4j
public final class DbfEncodingDetector {
    private static final long SAMPLE_BYTES = 2L * 1024 * 1024;

    private DbfEncodingDetector() {
    }

    /** 保留严格 UTF-8 优先、GBK 中文佐证及无法判断时沿用配置的既有口径。 */
    public static String detect(File dbf, String fallbackCharset) throws IOException {
        if (dbf == null || !dbf.isFile()) return fallbackCharset;
        boolean utf8Valid = true;
        boolean gbkValid = true;
        boolean hasText = false;
        int chinese = 0;
        try (RandomAccessFile input = new RandomAccessFile(dbf, "r")) {
            if (input.length() < 33) return fallbackCharset;
            byte[] header = new byte[32];
            input.readFully(header);
            int headerSize = unsignedShort(header, 8);
            int recordSize = unsignedShort(header, 10);
            long recordCount = Integer.toUnsignedLong(ByteBuffer.wrap(header, 4, 4)
                    .order(java.nio.ByteOrder.LITTLE_ENDIAN).getInt());
            if (headerSize < 33 || headerSize > input.length() || recordSize < 2) return fallbackCharset;
            List<int[]> textFields = new ArrayList<>();
            int offset = 1;
            boolean terminated = false;
            while (input.getFilePointer() < headerSize) {
                int first = input.readUnsignedByte();
                if (first == 0x0D) {
                    terminated = true;
                    break;
                }
                if (input.getFilePointer() + 31 > headerSize) return fallbackCharset;
                byte[] descriptor = new byte[32];
                descriptor[0] = (byte) first;
                input.readFully(descriptor, 1, 31);
                int width = descriptor[16] & 0xFF;
                if (width == 0 || offset + width > recordSize) return fallbackCharset;
                // DBF 的 C 字段才是字符内容，B/I 等二进制列不能参与字符集判断。
                if (descriptor[11] == 'C') textFields.add(new int[] { offset, width });
                offset += width;
            }
            if (!terminated || textFields.isEmpty()) return fallbackCharset;
            long available = (input.length() - headerSize) / recordSize;
            long sampled = 0;
            input.seek(headerSize);
            byte[] record = new byte[recordSize];
            for (long i = 0; i < Math.min(recordCount, available) && sampled < SAMPLE_BYTES; i++) {
                input.readFully(record);
                sampled += recordSize;
                if (record[0] == '*') continue;
                for (int[] field : textFields) {
                    int length = field[1];
                    while (length > 0 && (record[field[0] + length - 1] == ' ' || record[field[0] + length - 1] == 0)) length--;
                    if (length == 0) continue;
                    hasText = true;
                    if (utf8Valid && decode(record, field[0], length, StandardCharsets.UTF_8) == null) utf8Valid = false;
                    if (gbkValid) {
                        String value = decode(record, field[0], length, Charset.forName("GBK"));
                        if (value == null) gbkValid = false;
                        else for (int j = 0; j < value.length(); j++) {
                            char ch = value.charAt(j);
                            if ((ch >= 0x4E00 && ch <= 0x9FFF) || (ch >= 0x3000 && ch <= 0x303F)) chinese++;
                        }
                    }
                }
                if (!utf8Valid && !gbkValid) break;
            }
        }
        if (hasText && utf8Valid) return "UTF-8";
        if (hasText && gbkValid && chinese >= 3) return "GBK";
        log.warn("[DBF编码探测] 字符字段无法确认编码，沿用配置 {}", fallbackCharset);
        return fallbackCharset;
    }

    private static int unsignedShort(byte[] bytes, int offset) {
        return (bytes[offset] & 0xFF) | ((bytes[offset + 1] & 0xFF) << 8);
    }

    private static String decode(byte[] bytes, int offset, int length, Charset charset) {
        try {
            return charset.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(bytes, offset, length)).toString();
        } catch (CharacterCodingException ignored) {
            return null;
        }
    }
}