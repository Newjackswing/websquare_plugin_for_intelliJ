package com.websquare.idea.lang;

import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.psi.PsiFile;
import com.intellij.psi.xml.XmlFile;
import com.intellij.psi.xml.XmlTag;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

/** WebSquare 화면 XML 판별 유틸. */
public final class WsXmlUtil {

    public static final String W2_NS = "http://www.inswave.com/websquare";
    public static final String XF_NS = "http://www.w3.org/2002/xforms";

    private WsXmlUtil() {
    }

    /**
     * Eclipse 플러그인과 같은 기준입니다. 루트가 html 이고
     * xmlns:w2="http://www.inswave.com/websquare" 가 선언돼 있으면 WebSquare 화면입니다.
     */
    public static boolean isWebSquareXml(@Nullable PsiFile file) {
        if (!(file instanceof XmlFile xml)) return false;
        XmlTag root = xml.getRootTag();
        if (root == null) return false;
        if (!"html".equals(root.getLocalName())) return false;
        for (var attr : root.getAttributes()) {
            String n = attr.getName();
            String v = attr.getValue();
            if (n != null && n.startsWith("xmlns:") && W2_NS.equals(v)) return true;
        }
        return false;
    }

    /** PSI 없이 파일 앞부분만 읽어 판별합니다. 에디터 provider 에서 사용. */
    public static boolean isWebSquareXmlByHead(@Nullable VirtualFile vf) {
        if (vf == null || vf.isDirectory()) return false;
        if (!"xml".equalsIgnoreCase(vf.getExtension())) return false;
        try {
            byte[] bytes = vf.contentsToByteArray();
            int len = Math.min(bytes.length, 8192);
            String head = new String(bytes, 0, len, StandardCharsets.UTF_8);
            return head.contains(W2_NS) && head.contains("<html");
        } catch (IOException e) {
            return false;
        }
    }

    /** 태그의 접두사를 뺀 이름. */
    public static String localName(@Nullable XmlTag tag) {
        return tag == null ? "" : tag.getLocalName();
    }
}
