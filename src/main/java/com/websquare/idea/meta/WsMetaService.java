package com.websquare.idea.meta;

import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.diagnostic.Logger;
import com.websquare.idea.WsResource;
import com.websquare.idea.WsSettings;
import org.jetbrains.annotations.Nullable;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * WebSquareConfig.xml 을 읽어 컴포넌트 정의를 메모리에 올립니다.
 * 설정이 바뀌면 invalidate() 로 다시 읽습니다.
 */
public final class WsMetaService {

    private static final Logger LOG = Logger.getInstance(WsMetaService.class);

    private volatile Map<String, WsComponent> byId = Collections.emptyMap();
    private volatile boolean loaded = false;
    private volatile String loadedFrom = null;
    private volatile String lastError = null;

    public static WsMetaService getInstance() {
        return ApplicationManager.getApplication().getService(WsMetaService.class);
    }

    public synchronized void invalidate() {
        loaded = false;
        byId = Collections.emptyMap();
        loadedFrom = null;
        lastError = null;
    }

    public @Nullable String getLoadedFrom() {
        ensureLoaded();
        return loadedFrom;
    }

    public @Nullable String getLastError() {
        ensureLoaded();
        return lastError;
    }

    public Map<String, WsComponent> components() {
        ensureLoaded();
        return byId;
    }

    public @Nullable WsComponent component(String id) {
        return components().get(id);
    }

    /** 태그 이름(접두사 포함 가능)으로 컴포넌트를 찾습니다. */
    public @Nullable WsComponent byTagName(@Nullable String tagName) {
        if (tagName == null) return null;
        int c = tagName.indexOf(':');
        String local = c >= 0 ? tagName.substring(c + 1) : tagName;
        return components().get(local);
    }

    private void ensureLoaded() {
        if (loaded) return;
        synchronized (this) {
            if (loaded) return;
            loaded = true;
            WsResource cfg = WsSettings.getInstance().findComponentConfig();
            if (cfg == null) {
                lastError = "WebSquareConfig.xml 을 찾지 못했습니다."
                        + " 설정에서 WebSquare Studio 폴더를 지정하십시오.";
                return;
            }
            try {
                byId = parse(cfg);
                loadedFrom = cfg.label();
                LOG.info("WebSquare 컴포넌트 " + byId.size() + "개 로드: " + cfg);
            } catch (Exception e) {
                lastError = "WebSquareConfig.xml 파싱 실패: " + e.getMessage();
                LOG.warn("WebSquareConfig.xml 파싱 실패: " + cfg, e);
            }
        }
    }

    private static Map<String, WsComponent> parse(WsResource cfg) throws Exception {
        DocumentBuilderFactory f = DocumentBuilderFactory.newInstance();
        // 외부 엔티티 차단
        f.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "");
        f.setAttribute(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");
        f.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        f.setExpandEntityReferences(false);
        DocumentBuilder b = f.newDocumentBuilder();

        Document doc;
        try (var in = cfg.open()) {
            doc = b.parse(in);
        }

        Map<String, WsComponent> out = new LinkedHashMap<>();
        NodeList comps = doc.getElementsByTagName("component");
        for (int i = 0; i < comps.getLength(); i++) {
            Element c = (Element) comps.item(i);
            String id = c.getAttribute("id");
            if (id == null || id.isBlank()) continue;

            List<WsProperty> props = new ArrayList<>();
            Element propsEl = firstChild(c, "properties");
            if (propsEl != null) {
                for (Element p : children(propsEl, "property")) {
                    String name = p.getAttribute("name");
                    if (name == null || name.isBlank() || "*".equals(name)) continue;
                    List<String> opts = new ArrayList<>();
                    for (Element o : children(p, "option")) {
                        String v = o.getAttribute("value");
                        if (v != null && !v.isBlank()) opts.add(v);
                    }
                    props.add(new WsProperty(
                            name,
                            nullIfBlank(p.getAttribute("type")),
                            "yes".equalsIgnoreCase(p.getAttribute("necessary")),
                            nullIfBlank(p.getAttribute("default")),
                            nullIfBlank(p.getAttribute("description")),
                            opts));
                }
            }

            List<WsEvent> events = new ArrayList<>();
            Element evEl = firstChild(c, "events");
            if (evEl != null) {
                for (Element e : children(evEl, "property")) {
                    String name = e.getAttribute("name");
                    if (name == null || name.isBlank()) continue;
                    events.add(new WsEvent(name,
                            nullIfBlank(e.getAttribute("type")),
                            nullIfBlank(e.getAttribute("description"))));
                }
            }

            List<String> parents = new ArrayList<>();
            Element parEl = firstChild(c, "parents");
            if (parEl != null) {
                for (Element p : children(parEl, "parent")) {
                    String pid = p.getAttribute("id");
                    if (pid != null && !pid.isBlank()) parents.add(pid);
                }
            }

            out.put(id, new WsComponent(
                    id,
                    c.getAttribute("display"),
                    nullIfBlank(c.getAttribute("category")),
                    nullIfBlank(c.getAttribute("namespaceURI")),
                    nullIfBlank(c.getAttribute("realType")),
                    nullIfBlank(c.getAttribute("summary")),
                    nullIfBlank(c.getAttribute("componentDesc")),
                    "true".equalsIgnoreCase(c.getAttribute("isContainer")),
                    !"false".equalsIgnoreCase(c.getAttribute("visible")),
                    !c.getAttribute("deprecated").isBlank(),
                    props, events, parents));
        }
        return Collections.unmodifiableMap(out);
    }

    private static @Nullable String nullIfBlank(@Nullable String s) {
        return s == null || s.isBlank() ? null : s;
    }

    private static @Nullable Element firstChild(Element parent, String name) {
        for (Element e : children(parent, name)) return e;
        return null;
    }

    private static List<Element> children(Element parent, String name) {
        List<Element> out = new ArrayList<>();
        NodeList nl = parent.getChildNodes();
        for (int i = 0; i < nl.getLength(); i++) {
            Node n = nl.item(i);
            if (n.getNodeType() == Node.ELEMENT_NODE && name.equals(n.getNodeName())) {
                out.add((Element) n);
            }
        }
        return out;
    }
}
