package com.websquare.idea.web;

import org.jetbrains.annotations.NotNull;

import java.io.IOException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 파일을 글자로 읽습니다.
 *
 * WebSquare 프로젝트의 XML·CSS·JS 는 UTF-8 과 EUC-KR(CP949) 이 섞여 있습니다.
 * BOM, XML·CSS 선언, 그리고 UTF-8 로 올바른지를 보고 고릅니다.
 */
public final class WsFiles {

    private static final Pattern XML_ENCODING = Pattern.compile(
            "<\\?xml[^>]*encoding\\s*=\\s*[\"']([^\"']+)[\"']", Pattern.CASE_INSENSITIVE);
    private static final Pattern CSS_CHARSET = Pattern.compile(
            "^@charset\\s+[\"']([^\"']+)[\"']", Pattern.CASE_INSENSITIVE);

    private static final Charset EUC_KR = charset("EUC-KR");
    private static final Charset CP949 = charset("x-windows-949");

    private WsFiles() {
    }

    public static @NotNull String readText(@NotNull Path file) throws IOException {
        return decode(Files.readAllBytes(file));
    }

    public static @NotNull String decode(byte @NotNull [] bytes) {
        if (bytes.length >= 3 && (bytes[0] & 0xFF) == 0xEF
                && (bytes[1] & 0xFF) == 0xBB && (bytes[2] & 0xFF) == 0xBF) {
            return new String(bytes, 3, bytes.length - 3, StandardCharsets.UTF_8);
        }
        if (bytes.length >= 2 && (bytes[0] & 0xFF) == 0xFF && (bytes[1] & 0xFF) == 0xFE) {
            return new String(bytes, 2, bytes.length - 2, StandardCharsets.UTF_16LE);
        }
        if (bytes.length >= 2 && (bytes[0] & 0xFF) == 0xFE && (bytes[1] & 0xFF) == 0xFF) {
            return new String(bytes, 2, bytes.length - 2, StandardCharsets.UTF_16BE);
        }

        String head = new String(bytes, 0, Math.min(bytes.length, 200), StandardCharsets.ISO_8859_1);
        String declared = declared(head);
        boolean utf8 = isUtf8(bytes);

        // 선언이 한글 완성형이면 UTF-8 로도 읽히는 짧은 파일이라도 선언을 따릅니다.
        if (declared != null && isKorean(declared)) {
            return new String(bytes, korean());
        }
        if (utf8) return new String(bytes, StandardCharsets.UTF_8);
        return new String(bytes, korean());
    }

    private static String declared(String head) {
        Matcher m = XML_ENCODING.matcher(head);
        if (m.find()) return m.group(1).trim();
        m = CSS_CHARSET.matcher(head.stripLeading());
        if (m.find()) return m.group(1).trim();
        return null;
    }

    private static boolean isKorean(String name) {
        String n = name.toUpperCase().replace("_", "-");
        return n.equals("EUC-KR") || n.equals("KS-C-5601-1987") || n.equals("KSC5601")
                || n.equals("CP949") || n.equals("MS949") || n.equals("WINDOWS-949")
                || n.equals("X-WINDOWS-949");
    }

    private static Charset korean() {
        if (CP949 != null) return CP949;
        if (EUC_KR != null) return EUC_KR;
        return StandardCharsets.UTF_8;
    }

    private static Charset charset(String name) {
        try {
            return Charset.forName(name);
        } catch (Exception e) {
            return null;
        }
    }

    /** 바이트열이 올바른 UTF-8 인지. 반복문으로 돌려 재귀를 쓰지 않습니다. */
    public static boolean isUtf8(byte[] b) {
        int i = 0;
        while (i < b.length) {
            int c = b[i] & 0xFF;
            if (c <= 0x7F) {
                i++;
                continue;
            }
            int need;
            int min;
            int cp;
            if (c >= 0xC2 && c <= 0xDF) {
                need = 1;
                min = 0x80;
                cp = c & 0x1F;
            } else if (c >= 0xE0 && c <= 0xEF) {
                need = 2;
                min = 0x800;
                cp = c & 0x0F;
            } else if (c >= 0xF0 && c <= 0xF4) {
                need = 3;
                min = 0x10000;
                cp = c & 0x07;
            } else {
                return false;
            }
            if (i + need >= b.length + 1) return false;
            if (i + need > b.length - 1) return false;
            for (int k = 1; k <= need; k++) {
                int cc = b[i + k] & 0xFF;
                if ((cc & 0xC0) != 0x80) return false;
                cp = (cp << 6) | (cc & 0x3F);
            }
            if (cp < min || cp > 0x10FFFF || (cp >= 0xD800 && cp <= 0xDFFF)) return false;
            i += need + 1;
        }
        return true;
    }
}
