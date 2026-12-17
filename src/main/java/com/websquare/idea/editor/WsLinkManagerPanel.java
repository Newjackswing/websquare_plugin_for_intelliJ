package com.websquare.idea.editor;

import com.intellij.openapi.fileChooser.FileChooser;
import com.intellij.openapi.fileChooser.FileChooserDescriptorFactory;
import com.intellij.openapi.ide.CopyPasteManager;
import com.intellij.openapi.progress.ProgressIndicator;
import com.intellij.openapi.progress.Task;
import com.intellij.openapi.project.DumbService;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.Messages;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.ui.JBColor;
import com.intellij.ui.components.ActionLink;
import com.intellij.ui.components.JBCheckBox;
import com.intellij.ui.components.JBLabel;
import com.intellij.ui.components.JBPanel;
import com.intellij.ui.components.JBScrollPane;
import com.intellij.util.ui.JBUI;
import com.intellij.util.ui.UIUtil;
import com.websquare.idea.web.WsAutoLink;
import com.websquare.idea.web.WsCallChain;
import com.websquare.idea.web.WsLinks;
import com.websquare.idea.web.WsOpen;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import javax.swing.*;
import java.awt.*;
import java.awt.datatransfer.StringSelection;
import java.awt.event.ActionListener;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.ObjIntConsumer;

/**
 * {@code + 연결} 탭.
 *
 * 서버 쪽 파일(Controller·Service·Mapper·MyBatis…)을 화면에 붙이는 곳입니다.
 * 붙인 것만 탭으로 생기므로, 탭 줄이 쓸데없이 길어지지 않습니다.
 *
 * 위쪽 <b>호출 흐름</b> 은 Submission 마다 Controller 메서드 → Service → DAO → 쿼리를
 * 보여 주고, 누르면 그 메서드·쿼리 자리로 갑니다({@link WsCallChain}).
 *
 * 탭 목록은 모든 화면이 함께 쓰고, 어떤 파일을 붙였는지는 화면마다 따로입니다.
 */
public final class WsLinkManagerPanel {

    /**
     * 패널을 다시 만들어도 남아야 하는 것. 패널은 연결이 바뀔 때마다 새로 만들어지므로
     * 흐름(분석 결과)은 편집기 쪽이 들고 있다가 넘겨줍니다.
     */
    public static final class State {
        @Nullable List<WsCallChain.Flow> flows;
        /** flows 를 구할 때의 Submission action 목록. */
        @Nullable String flowSignature;
        /** 가장 최근에 읽은 Submission action 목록. */
        @Nullable String currentSignature;
        boolean loading;
        @Nullable String error;
        @Nullable Map<String, List<VirtualFile>> candidates;
        boolean loadingCandidates;
        /** 스크롤 위치. 다시 그리거나 탭을 다시 만들어도 보던 자리에 머뭅니다. */
        int scrollY;
        /** 흐름을 마지막으로 구한 시각(새로 고침이 됐는지 보이게). */
        @Nullable String flowTime;
        /** 지금 보이는 패널을 다시 그리는 것. 백그라운드 작업이 끝났을 때 옛 패널 대신 이걸 부릅니다. */
        @Nullable Runnable refresh;

        void refresh() {
            Runnable r = refresh;
            if (r != null) r.run();
        }
    }

    private static final Map<String, String> KIND_LABEL = Map.of(
            "controller", "Controller", "service", "Service", "serviceImpl", "ServiceImpl",
            "mapper", "DAO/Mapper", "mybatis", "SQL");

    private final Project project;
    private final VirtualFile screen;
    private final Runnable onChanged;
    private final State state;
    private final ObjIntConsumer<VirtualFile> navigate;
    private final JBPanel<?> root = new JBPanel<>(new BorderLayout());

    public WsLinkManagerPanel(@NotNull Project project, @NotNull VirtualFile screen,
                              @NotNull Runnable onChanged, @NotNull State state,
                              @NotNull ObjIntConsumer<VirtualFile> navigate) {
        this.project = project;
        this.screen = screen;
        this.onChanged = onChanged;
        this.state = state;
        this.navigate = navigate;
        state.refresh = this::rebuild;
        rebuild();
    }

    public @NotNull JComponent getComponent() {
        return root;
    }

    public void rebuild() {
        root.removeAll();

        JBPanel<?> rows = new JBPanel<>(new GridBagLayout());
        rows.setBorder(JBUI.Borders.empty(12));
        GridBagConstraints c = new GridBagConstraints();
        c.gridx = 0;
        c.gridy = 0;
        c.anchor = GridBagConstraints.WEST;
        c.insets = JBUI.insetsBottom(10);
        c.weightx = 1;
        c.fill = GridBagConstraints.HORIZONTAL;

        rows.add(title(), c);
        c.gridy++;

        for (JComponent banner : banners()) {
            rows.add(banner, c);
            c.gridy++;
        }

        rows.add(flowSection(), c);
        c.gridy++;

        rows.add(section("파일 연결"), c);
        c.gridy++;
        for (WsLinks.Tab tab : WsLinks.tabs()) {
            rows.add(row(tab), c);
            c.gridy++;
        }

        JBPanel<?> bottom = new JBPanel<>(new FlowLayout(FlowLayout.LEFT, JBUI.scale(8), 0));
        bottom.add(tip(new ActionLink("자동 연결", (ActionListener) e -> autoLink(false)),
                "Submission action → Controller 메서드 → 부르는 Service → ServiceImpl → DAO/Mapper → 쿼리를"
                        + " 따라가 한 번에 연결합니다. 다시 누르면 새로 찾고, 이제 안 쓰는 것은 해제할지 묻습니다"));
        bottom.add(tip(new ActionLink("탭 추가", (ActionListener) e -> addTab()),
                "연결 종류를 하나 더 만듭니다. 모든 화면에 생깁니다"));
        bottom.add(tip(new ActionLink("상태 복사", (ActionListener) e ->
                        CopyPasteManager.getInstance().setContents(
                                new StringSelection(WsLinks.dump(project, screen.getPath())))),
                "무엇이 어떻게 저장돼 있는지 클립보드로 복사합니다."
                        + " 연결이 안 보일 때 그대로 붙여 보내면 됩니다"));
        rows.add(bottom, c);
        c.gridy++;

        // 남는 공간을 아래로 밀어 행들이 위에 붙게 합니다.
        c.weighty = 1;
        c.fill = GridBagConstraints.BOTH;
        rows.add(new JBPanel<>(), c);

        JBScrollPane scroll = new JBScrollPane(rows);
        root.add(scroll, BorderLayout.CENTER);
        int keep = state.scrollY;
        SwingUtilities.invokeLater(() -> {
            scroll.getVerticalScrollBar().setValue(keep);
            scroll.getVerticalScrollBar().addAdjustmentListener(e -> state.scrollY = e.getValue());
        });
        root.revalidate();
        root.repaint();
    }

    private JComponent title() {
        JBPanel<?> p = new JBPanel<>(new BorderLayout());
        p.add(new JBLabel("<html><b>서버 쪽 파일 연결</b><br>"
                + "붙인 파일은 탭으로 생기고, IntelliJ 에디터로 열립니다 —"
                + " 자동완성·정의로 이동·포맷·검사가 그대로 동작합니다.<br>"
                + "<b>호출 흐름</b> 의 이름을 누르면 그 메서드·쿼리로 갑니다.<br>"
                + "왼쪽 체크를 끄면 그 종류는 탭으로 만들지 않습니다(연결은 남습니다).<br>"
                + "연결은 이 화면(" + screen.getName() + ")에만, 이 프로젝트에 저장됩니다."
                + " 탭 목록은 모든 화면이 함께 씁니다.</html>"), BorderLayout.CENTER);
        return p;
    }

    private static JComponent section(String text) {
        JBLabel l = new JBLabel("<html><b>" + text + "</b></html>");
        l.setBorder(JBUI.Borders.compound(JBUI.Borders.customLineBottom(JBColor.border()), JBUI.Borders.emptyBottom(2)));
        return l;
    }

    private String label(@NotNull String id) {
        for (WsLinks.Tab t : WsLinks.tabs()) {
            if (t.id().equals(id)) return t.label();
        }
        return id;
    }

    /** 디스크에 그 파일이 실제로 있는지. VFS 를 거치지 않습니다. */
    private static boolean onDisk(@NotNull String path) {
        try {
            return java.nio.file.Files.exists(java.nio.file.Path.of(path));
        } catch (Exception e) {
            // 경로 꼴이 이상하면 판단하지 않습니다 — 없다고 하지 않는 쪽으로.
            return true;
        }
    }

    // ---------- 알림 ----------

    /** 연결한 파일 가운데 디스크에 없는 것({@code tabId → 경로들}). */
    private Map<String, List<String>> missingFiles() {
        Map<String, List<String>> out = new LinkedHashMap<>();
        for (WsLinks.Tab tab : WsLinks.tabs()) {
            for (String path : WsLinks.linkedPaths(project, screen.getPath(), tab.id())) {
                VirtualFile vf = WsOpen.find(path);
                // WsOpen.find 가 EDT 에서 null 인 것은 "없음" 이 아닙니다(새로고침을 안 함).
                // 디스크에 실제로 없을 때만 없다고 합니다.
                if ((vf == null || !vf.isValid()) && !onDisk(path)) {
                    out.computeIfAbsent(tab.id(), k -> new ArrayList<>()).add(path);
                }
            }
        }
        return out;
    }

    private List<JComponent> banners() {
        List<JComponent> out = new ArrayList<>();

        Map<String, List<String>> missing = missingFiles();
        int count = missing.values().stream().mapToInt(List::size).sum();
        if (count > 0) {
            JBPanel<?> p = banner("연결한 파일 " + count + "개가 디스크에 없습니다(지워졌거나 옮겨졌습니다).");
            p.add(tip(new ActionLink("없는 것 모두 해제", (ActionListener) e -> {
                missing.forEach((tabId, paths) -> paths.forEach(path ->
                        WsLinks.removeLink(project, screen.getPath(), tabId, path)));
                onChanged.run();
            }), "디스크에 없는 파일의 연결만 끊습니다"));
            p.add(tip(new ActionLink("다시 찾기", (ActionListener) e -> autoLink(false)),
                    "자동 연결을 다시 돌립니다"));
            out.add(p);
        }

        String stored = WsLinks.autoSignature(project, screen.getPath());
        String now = state.currentSignature;
        if (stored != null && now != null && !stored.equals(now)) {
            Set<String> before = new TreeSet<>(lines(stored)), after = new TreeSet<>(lines(now));
            Set<String> added = new TreeSet<>(after), removed = new TreeSet<>(before);
            added.removeAll(before);
            removed.removeAll(after);
            StringBuilder sb = new StringBuilder("자동 연결 뒤에 화면의 Submission 이 바뀌었습니다.");
            if (!added.isEmpty()) sb.append(" 추가: ").append(String.join(", ", added)).append('.');
            if (!removed.isEmpty()) sb.append(" 빠짐: ").append(String.join(", ", removed)).append('.');
            JBPanel<?> p = banner(sb.toString());
            p.add(tip(new ActionLink("다시 찾기", (ActionListener) e -> autoLink(false)),
                    "자동 연결을 다시 돌립니다. 이제 안 쓰는 연결은 해제할지 묻습니다"));
            out.add(p);
        }
        return out;
    }

    private static List<String> lines(String s) {
        List<String> out = new ArrayList<>();
        for (String line : s.split("\n")) if (!line.isBlank()) out.add(line);
        return out;
    }

    private static JBPanel<?> banner(String text) {
        JBPanel<?> p = new JBPanel<>(new FlowLayout(FlowLayout.LEFT, JBUI.scale(8), JBUI.scale(4)));
        p.setBackground(JBUI.CurrentTheme.Banner.WARNING_BACKGROUND);
        p.setBorder(JBUI.Borders.customLine(JBUI.CurrentTheme.Banner.WARNING_BORDER_COLOR));
        JBLabel l = new JBLabel(text);
        p.add(l);
        return p;
    }

    // ---------- 호출 흐름 ----------

    private JComponent flowSection() {
        JBPanel<?> box = new JBPanel<>(new GridBagLayout());
        GridBagConstraints c = new GridBagConstraints();
        c.gridx = 0;
        c.gridy = 0;
        c.anchor = GridBagConstraints.WEST;
        c.weightx = 1;
        c.fill = GridBagConstraints.HORIZONTAL;

        JBPanel<?> head = new JBPanel<>(new FlowLayout(FlowLayout.LEFT, JBUI.scale(8), 0));
        head.add(new JBLabel("<html><b>호출 흐름</b></html>"));
        if (!state.loading) {
            head.add(tip(new ActionLink("새로 고침", (ActionListener) e -> {
                state.flows = null;
                loadFlows();
                // 찾는 동안 "흐름을 찾는 중…" 이 보이게 바로 다시 그립니다. 예전엔
                // 끝날 때까지 그대로여서 눌러도 반응이 없는 것처럼 보였습니다.
                state.refresh();
            }), "자바·매퍼 XML 을 고친 뒤 흐름을 다시 구합니다"));
            if (state.flowTime != null) head.add(dim(state.flowTime + " 에 구함"));
        }
        head.setBorder(JBUI.Borders.compound(JBUI.Borders.customLineBottom(JBColor.border()), JBUI.Borders.emptyBottom(2)));
        box.add(head, c);
        c.gridy++;

        List<WsCallChain.Flow> flows = state.flows;
        if (state.loading && flows == null) {
            box.add(dim("흐름을 찾는 중…"), c);
            return box;
        }
        if (state.error != null) {
            box.add(warn(state.error), c);
            c.gridy++;
        }
        if (flows == null) {
            box.add(dim("이 탭을 열면 구합니다."), c);
            return box;
        }
        if (flows.isEmpty()) {
            box.add(dim("화면에 Submission(action) 이 없습니다."), c);
            return box;
        }
        Set<String> linked = linkedSet();
        for (WsCallChain.Flow flow : flows) {
            WsCallChain.Submission sub = flow.submission();
            JBLabel h = new JBLabel("<html><b>" + esc(sub.id().isEmpty() ? "(id 없음)" : sub.id())
                    + "</b>&nbsp;&nbsp;" + esc(sub.action()) + "</html>");
            h.setBorder(JBUI.Borders.emptyTop(6));
            box.add(h, c);
            c.gridy++;
            for (String note : flow.notes()) {
                box.add(indent(warn(note), 1), c);
                c.gridy++;
            }
            for (WsCallChain.Node node : flow.roots()) {
                c.gridy = addNode(box, c, node, 1, linked);
            }
        }
        return box;
    }

    private int addNode(JBPanel<?> box, GridBagConstraints c, WsCallChain.Node node, int depth, Set<String> linked) {
        JBPanel<?> line = new JBPanel<>(new FlowLayout(FlowLayout.LEFT, JBUI.scale(6), 0));
        JBLabel kind = new JBLabel(KIND_LABEL.getOrDefault(node.kind(), node.kind()));
        kind.setForeground(UIUtil.getContextHelpForeground());
        kind.setPreferredSize(new Dimension(JBUI.scale(84), kind.getPreferredSize().height));
        line.add(kind);
        VirtualFile vf = node.file();
        if (vf != null) {
            int offset = node.offset();
            line.add(tip(new ActionLink(node.label(), (ActionListener) e -> navigate.accept(vf, offset)),
                    WsLinkTab.relative(project, vf)));
            if (linked.contains(vf.getPath())) {
                line.add(dim("연결됨"));
            } else {
                line.add(tip(new ActionLink("연결", (ActionListener) e -> {
                    WsLinks.addLink(project, screen.getPath(), WsLinks.tabIdFor(node.kind()), vf.getPath());
                    onChanged.run();
                }), "이 파일을 " + KIND_LABEL.getOrDefault(node.kind(), node.kind()) + " 탭에 붙입니다"));
            }
        } else {
            line.add(new JBLabel(node.label()));
        }
        if (node.note() != null) line.add(warn(node.note()));
        box.add(indent(line, depth), c);
        c.gridy++;
        for (WsCallChain.Node child : node.children()) {
            c.gridy = addNode(box, c, child, depth + 1, linked);
        }
        return c.gridy;
    }

    /** 이 화면에 붙은 파일들(절대경로). 어느 탭에 붙였든 붙은 것은 붙은 것입니다. */
    private Set<String> linkedSet() {
        Set<String> out = new LinkedHashSet<>();
        for (WsLinks.Tab tab : WsLinks.tabs()) {
            out.addAll(WsLinks.linkedPaths(project, screen.getPath(), tab.id()));
        }
        return out;
    }

    private static JComponent indent(JComponent c, int depth) {
        JBPanel<?> p = new JBPanel<>(new BorderLayout());
        p.setBorder(JBUI.Borders.emptyLeft(16 * depth));
        p.add(c, BorderLayout.CENTER);
        return p;
    }

    private static JBLabel dim(String text) {
        JBLabel l = new JBLabel(text);
        l.setForeground(UIUtil.getContextHelpForeground());
        return l;
    }

    private static JBLabel warn(String text) {
        JBLabel l = new JBLabel(text);
        l.setForeground(JBColor.namedColor("Label.errorForeground", JBColor.RED));
        return l;
    }

    private static String esc(String s) {
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }

    // ---------- 파일 연결 ----------

    private JComponent row(@NotNull WsLinks.Tab tab) {
        JBPanel<?> p = new JBPanel<>(new GridBagLayout());
        GridBagConstraints c = new GridBagConstraints();
        c.gridx = 0;
        c.gridy = 0;
        c.anchor = GridBagConstraints.NORTHWEST;
        c.insets = JBUI.insetsRight(8);

        JBCheckBox show = new JBCheckBox(tab.label(), WsLinks.tabVisible(tab.id()));
        show.setToolTipText("끄면 이 종류는 탭으로 만들지 않습니다. 연결은 그대로 남습니다");
        show.addActionListener(e -> {
            WsLinks.setTabVisible(tab.id(), show.isSelected());
            onChanged.run();
        });
        show.setPreferredSize(new Dimension(JBUI.scale(140), show.getPreferredSize().height));
        p.add(show, c);

        c.gridx = 1;
        c.weightx = 1;
        c.fill = GridBagConstraints.HORIZONTAL;
        p.add(files(tab), c);

        c.gridx = 2;
        c.weightx = 0;
        c.fill = GridBagConstraints.NONE;
        JBPanel<?> acts = new JBPanel<>(new FlowLayout(FlowLayout.LEFT, JBUI.scale(8), 0));
        acts.add(tip(new ActionLink("이름", (ActionListener) e -> renameTab(tab)),
                "탭 이름을 바꿉니다. 모든 화면에 적용됩니다"));
        acts.add(tip(new ActionLink("삭제", (ActionListener) e -> removeTab(tab)),
                "탭을 없앱니다. 모든 화면에서 사라지며, 파일은 지우지 않습니다"));
        p.add(acts, c);
        return p;
    }

    /** 붙인 파일들과, 더 붙일 수 있는 길. 여러 개를 등록할 수 있습니다. */
    private JComponent files(@NotNull WsLinks.Tab tab) {
        JBPanel<?> box = new JBPanel<>(new GridBagLayout());
        GridBagConstraints c = new GridBagConstraints();
        c.gridx = 0;
        c.gridy = 0;
        c.anchor = GridBagConstraints.WEST;
        c.weightx = 1;
        c.fill = GridBagConstraints.HORIZONTAL;

        List<String> paths = WsLinks.linkedPaths(project, screen.getPath(), tab.id());
        for (String path : paths) {
            VirtualFile linked = WsOpen.find(path);
            // 못 찾았다고 지우지 않습니다. 디스크에 없으면 "없음" 으로 보여 주고
            // 사용자가 해제하거나 다시 찾게 합니다(위쪽 알림).
            boolean missing = (linked == null || !linked.isValid()) && !onDisk(path);
            JBPanel<?> line = new JBPanel<>(new FlowLayout(FlowLayout.LEFT, JBUI.scale(8), 0));
            String shown = linked != null ? WsLinkTab.relative(project, linked) : WsLinks.toStored(project, path);
            line.add(missing ? warn(shown + " (없음)") : new JBLabel(shown));
            line.add(tip(new ActionLink("해제", (ActionListener) e -> {
                WsLinks.removeLink(project, screen.getPath(), tab.id(), path);
                onChanged.run();
            }), "이 파일의 연결만 끊습니다. 파일은 지우지 않습니다"));
            box.add(line, c);
            c.gridy++;
        }

        JBPanel<?> add = new JBPanel<>(new FlowLayout(FlowLayout.LEFT, JBUI.scale(8), 0));
        if (paths.isEmpty()) add.add(new JBLabel("연결 안 됨"));
        add.add(tip(new ActionLink("파일 추가…", (ActionListener) e -> pickFile(tab)),
                "연결할 파일을 고릅니다. 여러 개 고를 수 있습니다"));
        Map<String, List<VirtualFile>> cands = state.candidates;
        int shown = 0;
        for (VirtualFile candidate : cands == null ? List.<VirtualFile>of() : cands.getOrDefault(tab.id(), List.of())) {
            if (paths.contains(candidate.getPath())) continue;
            add.add(tip(new ActionLink(candidate.getName(),
                            (ActionListener) e -> attach(tab, candidate)),
                    "눌러서 연결: " + WsLinkTab.relative(project, candidate)));
            if (++shown >= 4) break;
        }
        box.add(add, c);
        return box;
    }

    // ---------- 백그라운드 ----------

    /** 이 탭이 보일 때 호출합니다. */
    public void onShown() {
        // 탭을 열 때마다 저장된 연결을 다시 읽습니다.
        rebuild();
        if (state.candidates == null) loadCandidates();
        loadFlows();
    }

    /**
     * Submission 목록을 다시 읽고, 바뀌었거나 아직 없으면 흐름을 구합니다.
     * 목록이 같으면 흐름은 그대로 둡니다(자바를 고친 뒤에는 '새로 고침').
     */
    private void loadFlows() {
        if (state.loading) return;
        state.loading = true;
        state.error = null;
        new Task.Backgroundable(project, "WebSquare 호출 흐름 찾기", true) {
            private @Nullable List<WsCallChain.Flow> flows;
            private @Nullable String signature;

            @Override
            public void run(@NotNull ProgressIndicator indicator) {
                indicator.setIndeterminate(true);
                List<WsCallChain.Submission> subs = WsCallChain.submissions(project, screen);
                signature = WsCallChain.signature(subs);
                if (state.flows != null && signature.equals(state.flowSignature)) return;
                DumbService.getInstance(project).waitForSmartMode();
                flows = WsCallChain.flows(project, subs);
            }

            @Override
            public void onSuccess() {
                state.currentSignature = signature;
                if (flows != null) {
                    state.flows = flows;
                    state.flowSignature = signature;
                    state.flowTime = java.time.LocalTime.now().withNano(0).toString();
                }
            }

            @Override
            public void onThrowable(@NotNull Throwable error) {
                state.error = "흐름을 구하지 못했습니다: " + error.getMessage();
                com.intellij.openapi.diagnostic.Logger.getInstance(WsLinkManagerPanel.class)
                        .warn("호출 흐름을 구하지 못했습니다", error);
            }

            @Override
            public void onFinished() {
                state.loading = false;
                state.refresh();
            }
        }.queue();
    }

    /** 추천 파일을 백그라운드에서 한 번 구합니다. */
    private void loadCandidates() {
        if (state.loadingCandidates) return;
        state.loadingCandidates = true;
        new Task.Backgroundable(project, "WebSquare 연결 후보 찾기", true) {
            private final Map<String, List<VirtualFile>> found = new LinkedHashMap<>();

            @Override
            public void run(@NotNull ProgressIndicator indicator) {
                indicator.setIndeterminate(true);
                for (WsLinks.Tab tab : WsLinks.tabs()) {
                    indicator.checkCanceled();
                    found.put(tab.id(), WsLinks.candidates(project, screen, tab.id()));
                }
            }

            @Override
            public void onFinished() {
                state.loadingCandidates = false;
            }

            @Override
            public void onSuccess() {
                state.candidates = found;
                state.refresh();
            }
        }.queue();
    }

    /**
     * 호출 사슬을 따라가 한 번에 연결합니다.
     *
     * 프로젝트의 자바·XML 을 인덱스로 찾으므로 백그라운드에서 돌립니다.
     * silent 면 결과를 띄우지 않습니다.
     *
     * 전에 자동 연결이 붙였는데 이번에는 안 나온 파일은, 묻고 나서 해제합니다.
     * 사용자가 직접 붙인 파일은 건드리지 않습니다.
     */
    public void autoLink(boolean silent) {
        new Task.Backgroundable(project, "WebSquare 연결 파일 찾기", true) {
            private WsAutoLink.Result result;

            @Override
            public void run(@NotNull ProgressIndicator indicator) {
                indicator.setIndeterminate(true);
                DumbService.getInstance(project).waitForSmartMode();
                result = WsAutoLink.run(project, screen);
            }

            @Override
            public void onSuccess() {
                WsAutoLink.Result r = result;
                if (r == null) return;
                String screenPath = screen.getPath();
                WsLinks.markAutoTried(project, screenPath, r.signature());
                state.flows = r.flows();
                state.flowSignature = r.signature();
                state.currentSignature = r.signature();

                // 찾은 종류를 실제로 있는 탭에 맞춰 저장합니다. 탭 목록을
                // 건드린 적이 있으면 기본 id 가 없을 수 있습니다.
                Set<String> before = WsLinks.autoAdded(project, screenPath);
                Set<String> autoAdded = new LinkedHashSet<>(before);
                Set<String> foundNow = new LinkedHashSet<>();
                List<String> added = new ArrayList<>();
                Map<String, String> landed = new LinkedHashMap<>();
                r.found().forEach((id, list) -> {
                    String tabId = WsLinks.tabIdFor(id);
                    landed.put(id, tabId);
                    List<String> already = WsLinks.linkedPaths(project, screenPath, tabId);
                    for (VirtualFile f : list) {
                        foundNow.add(tabId + "|" + f.getPath());
                        if (already.contains(f.getPath())) continue;
                        WsLinks.addLink(project, screenPath, tabId, f.getPath());
                        autoAdded.add(tabId + "|" + f.getPath());
                        added.add("  " + label(tabId) + " — " + WsLinkTab.relative(project, f));
                    }
                });
                // 전에 자동으로 붙였고, 아직 붙어 있고, 이번에는 안 나온 것
                List<String> obsolete = new ArrayList<>();
                for (String item : before) {
                    if (foundNow.contains(item)) continue;
                    int bar = item.indexOf('|');
                    String tabId = item.substring(0, bar), path = item.substring(bar + 1);
                    if (WsLinks.linkedPaths(project, screenPath, tabId).contains(path)) obsolete.add(item);
                    else autoAdded.remove(item);
                }
                WsLinks.setAutoAdded(project, screenPath, autoAdded);

                if (silent) {
                    onChanged.run();
                    return;
                }

                StringBuilder sb = new StringBuilder();
                if (r.found().isEmpty()) {
                    sb.append("연결할 파일을 찾지 못했습니다.");
                } else if (added.isEmpty()) {
                    sb.append("새로 연결할 파일이 없습니다. 찾은 파일은 모두 이미 연결돼 있습니다.");
                } else {
                    sb.append("새로 연결했습니다:\n").append(String.join("\n", added)).append('\n');
                }
                if (!r.notes().isEmpty()) {
                    sb.append("\n").append(String.join("\n", r.notes()));
                }
                Messages.showInfoMessage(project, sb.toString(), "자동 연결");

                if (!obsolete.isEmpty()) {
                    StringBuilder q = new StringBuilder("전에 자동 연결이 붙였지만 이번에는 나오지 않은 파일입니다."
                            + " 연결을 해제할까요? (파일은 지우지 않습니다)\n\n");
                    for (String item : obsolete) {
                        int bar = item.indexOf('|');
                        q.append("  ").append(label(item.substring(0, bar))).append(" — ")
                                .append(WsLinks.toStored(project, item.substring(bar + 1))).append('\n');
                    }
                    int answer = Messages.showYesNoDialog(project, q.toString(), "자동 연결",
                            "해제", "그대로 둠", Messages.getQuestionIcon());
                    if (answer == Messages.YES) {
                        for (String item : obsolete) {
                            int bar = item.indexOf('|');
                            WsLinks.removeLink(project, screenPath, item.substring(0, bar), item.substring(bar + 1));
                        }
                    }
                }
                // 대화상자를 닫은 뒤에 다시 만듭니다. 떠 있는 동안 만들면 막힙니다.
                onChanged.run();
            }
        }.queue();
    }

    // ---------- 동작 ----------

    private void pickFile(@NotNull WsLinks.Tab tab) {
        VirtualFile[] picked = FileChooser.chooseFiles(
                FileChooserDescriptorFactory.createMultipleFilesNoJarsDescriptor()
                        .withTitle(tab.label() + " 파일 연결")
                        .withDescription("여러 개 고를 수 있습니다."),
                project, screen);
        boolean any = false;
        for (VirtualFile file : picked) {
            String problem = WsLinks.linkProblem(file, project);
            if (problem != null) {
                Messages.showWarningDialog(project, file.getName() + ": " + problem,
                        "연결할 수 없습니다");
                continue;
            }
            WsLinks.addLink(project, screen.getPath(), tab.id(), file.getPath());
            any = true;
        }
        if (any) onChanged.run();
    }

    private void attach(@NotNull WsLinks.Tab tab, @NotNull VirtualFile file) {
        String problem = WsLinks.linkProblem(file, project);
        if (problem != null) {
            Messages.showWarningDialog(project, problem, "연결할 수 없습니다");
            return;
        }
        WsLinks.addLink(project, screen.getPath(), tab.id(), file.getPath());
        onChanged.run();
    }

    private void addTab() {
        List<WsLinks.Tab> tabs = new ArrayList<>(WsLinks.tabs());
        String name = ask("새 탭 이름", "탭 추가", "");
        if (name == null) return;
        String problem = WsLinks.tabNameProblem(name, tabs, null);
        if (problem != null) {
            Messages.showWarningDialog(project, problem, "탭 추가");
            return;
        }
        tabs.add(new WsLinks.Tab(WsLinks.newTabId(tabs), name.trim()));
        WsLinks.setTabs(tabs);
        state.candidates = null;
        onChanged.run();
    }

    private void renameTab(@NotNull WsLinks.Tab tab) {
        List<WsLinks.Tab> tabs = new ArrayList<>(WsLinks.tabs());
        String name = ask("탭 이름", "이름 바꾸기", tab.label());
        if (name == null) return;
        String problem = WsLinks.tabNameProblem(name, tabs, tab.id());
        if (problem != null) {
            Messages.showWarningDialog(project, problem, "이름 바꾸기");
            return;
        }
        for (int i = 0; i < tabs.size(); i++) {
            if (tabs.get(i).id().equals(tab.id())) {
                tabs.set(i, new WsLinks.Tab(tab.id(), name.trim()));
            }
        }
        WsLinks.setTabs(tabs);
        onChanged.run();
    }

    private void removeTab(@NotNull WsLinks.Tab tab) {
        List<WsLinks.Tab> tabs = new ArrayList<>(WsLinks.tabs());
        if (tabs.size() <= 1) {
            Messages.showWarningDialog(project, "마지막 탭은 지울 수 없습니다.", "탭 삭제");
            return;
        }
        int answer = Messages.showYesNoDialog(project,
                "'" + tab.label() + "' 탭을 지울까요? 모든 화면에서 없어집니다."
                        + " 연결해 둔 파일 자체는 지워지지 않습니다.",
                "탭 삭제", Messages.getQuestionIcon());
        if (answer != Messages.YES) return;
        tabs.removeIf(t -> t.id().equals(tab.id()));
        WsLinks.setTabs(tabs);
        onChanged.run();
    }

    /** 마우스를 올리면 설명이 뜨게 합니다. */
    private static <T extends JComponent> T tip(@NotNull T component, @NotNull String text) {
        component.setToolTipText(text);
        return component;
    }

    private @Nullable String ask(@NotNull String message, @NotNull String title,
                                 @NotNull String initial) {
        return Messages.showInputDialog(project, message, title, null, initial, null);
    }
}
