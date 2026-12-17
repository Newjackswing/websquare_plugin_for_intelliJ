package com.websquare.idea.editor;

import com.intellij.openapi.Disposable;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.diagnostic.Logger;
import com.intellij.openapi.application.ModalityState;
import com.intellij.openapi.actionSystem.ActionManager;
import com.intellij.openapi.actionSystem.ActionUpdateThread;
import com.intellij.openapi.actionSystem.AnAction;
import com.intellij.openapi.actionSystem.AnActionEvent;
import com.intellij.openapi.actionSystem.CustomShortcutSet;
import com.intellij.openapi.actionSystem.IdeActions;
import com.intellij.openapi.command.undo.UndoManager;
import com.intellij.openapi.project.DumbAwareAction;
import com.intellij.openapi.fileEditor.FileEditorState;
import com.intellij.openapi.fileEditor.FileEditorStateLevel;
import com.intellij.openapi.fileEditor.TextEditor;
import com.intellij.openapi.fileEditor.impl.text.PsiAwareTextEditorProvider;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.util.Disposer;
import com.intellij.openapi.util.UserDataHolderBase;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.pom.Navigatable;
import com.intellij.ui.components.JBTabbedPane;
import com.websquare.idea.web.WsDesignerPanel;
import com.websquare.idea.web.WsLinks;
import com.websquare.idea.web.WsOpen;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import javax.swing.*;
import java.awt.event.InputEvent;
import java.awt.event.KeyEvent;
import java.beans.PropertyChangeListener;
import java.util.ArrayList;
import java.util.List;

/**
 * Eclipse WebSquare Studio 의 WqXMLMultiPageEditor 에 대응합니다.
 *
 * 탭은 둘입니다.
 * <ul>
 *   <li>{@code Design} — ForWebsquare5(MIT) 웹뷰. Design·Script·Source·
 *       DataCollection·Submission·팔레트·Property·Event·Style 이 모두 이 안에 있습니다.</li>
 *   <li>{@code Source} — IntelliJ XML 에디터.</li>
 * </ul>
 *
 * 문서를 바꾸는 경로는 웹뷰가 계산한 편집을 적용하는 한 곳뿐입니다
 * ({@link WsDesignerPanel}). 편집기가 제멋대로 다시 쓰는 일이 없어야 하므로,
 * 들여쓰기를 정규화하거나 블록을 재구성하는 동작은 두지 않습니다.
 *
 * FileEditor 가 아니라 TextEditor 를 구현합니다. 기본 XML 에디터를 대체하면서
 * FileEditor 만 구현하면, 내부 Editor 를 찾아 쓰는 플랫폼 액션들(우클릭 메뉴,
 * 리팩터링, 이동, VCS, 구조 보기 등)이 전부 비활성화됩니다.
 * getEditor() 로 Source 탭의 에디터를 넘겨 주면 그대로 동작합니다.
 */
public class WsMultiTabEditor extends UserDataHolderBase implements TextEditor {

    public static final int TAB_DESIGN = 0;
    public static final int TAB_SCRIPT = 1;
    public static final int TAB_SOURCE = 2;
    /** 연결한 파일 탭은 Source 뒤에 붙습니다. */
    private static final int FIRST_LINK_TAB = 3;

    private final Project project;
    private final VirtualFile file;
    private static final Logger LOG = Logger.getInstance(WsMultiTabEditor.class);

    private final JBTabbedPane tabs = new JBTabbedPane();
    private final TextEditor sourceEditor;
    private final WsDesignerPanel designer;
    private final WsScriptTab script;
    private final List<WsLinkTab> linkTabs = new ArrayList<>();
    private @Nullable WsLinkManagerPanel linkManager;
    /** 연결 패널을 다시 만들어도 남는 것(호출 흐름 분석 결과 등). */
    private final WsLinkManagerPanel.State linkState = new WsLinkManagerPanel.State();
    private @Nullable Disposable linkScope;

    private final Disposable disposable = Disposer.newDisposable("WebSquareEditor");

    public WsMultiTabEditor(@NotNull Project project, @NotNull VirtualFile file) {
        this.project = project;
        this.file = file;

        sourceEditor = (TextEditor) new PsiAwareTextEditorProvider()
                .createEditor(project, file);
        Disposer.register(disposable, sourceEditor);

        designer = new WsDesignerPanel(project, file,
                sourceEditor.getEditor().getDocument());
        Disposer.register(disposable, designer);

        script = new WsScriptTab(project, file, sourceEditor.getEditor().getDocument(),
                this::selectSourceTab, disposable);

        tabs.insertTab("WebSquare", null, designer.getComponent(),
                "WebSquare 화면 디자인 (팔레트·Property·DataCollection·Submission)", TAB_DESIGN);
        tabs.insertTab("Script", null, script.getComponent(),
                "<script> 본문만 — 밖은 접어서 가립니다", TAB_SCRIPT);
        tabs.insertTab("Source", null, sourceEditor.getComponent(),
                "XML 원문 — IntelliJ 에디터", TAB_SOURCE);
        buildLinkTabs();
        tabs.setSelectedIndex(TAB_DESIGN);

        tabs.addChangeListener(e -> {
            designer.setActive(tabs.getSelectedIndex() == TAB_DESIGN);
            showEditorFor(tabs.getSelectedIndex());
            WsLinkManagerPanel manager = linkManager;
            if (manager != null && tabs.getSelectedIndex() == tabs.getTabCount() - 1) {
                manager.onShown();
            }
            // 탭이 바뀌면 getEditor() 결과가 달라집니다. 포커스를 그 탭으로 옮겨
            // 플랫폼이 데이터 컨텍스트를 다시 읽게 합니다.
            JComponent focus = getPreferredFocusedComponent();
            if (focus != null) SwingUtilities.invokeLater(focus::requestFocusInWindow);
        });

        designer.setIdeUndo(this::performUndo);
        installUndoRedo(designer.getComponent());
        installSelectParent(designer.getComponent());
    }

    /**
     * Ctrl+P: 고른 컴포넌트의 부모를 고릅니다(디자인 탭 우클릭 메뉴의 '부모 선택').
     * IDE 의 Ctrl+P(Parameter Info)가 먼저 가져가지 않게 디자이너에 직접 겁니다.
     * 입력칸에 포커스가 있으면 웹뷰가 쉽니다.
     */
    private void installSelectParent(@NotNull JComponent target) {
        new DumbAwareAction() {
            @Override
            public void update(@NotNull AnActionEvent e) {
                e.getPresentation().setEnabled(tabs.getSelectedIndex() == TAB_DESIGN);
            }

            @Override
            public @NotNull ActionUpdateThread getActionUpdateThread() {
                return ActionUpdateThread.EDT;
            }

            @Override
            public void actionPerformed(@NotNull AnActionEvent e) {
                designer.selectParent();
            }
        }.registerCustomShortcutSet(new CustomShortcutSet(
                KeyStroke.getKeyStroke(KeyEvent.VK_P, InputEvent.CTRL_DOWN_MASK)), target, disposable);
    }

    /**
     * 연결 탭(Controller·Service·Mapper·MyBatis…)을 Source 뒤에 붙입니다.
     *
     * 탭 목록은 모든 화면이 함께 쓰고, 어떤 파일을 붙였는지는 화면마다 따로입니다.
     * 탭을 추가·삭제·이름 변경하면 이 메서드로 다시 만듭니다.
     */
    private void buildLinkTabs() {
        // 에디터를 만들면 플랫폼이 문서를 읽습니다. EDT 에서는 쓰기 의도 읽기
        // 액션 안이어야 합니다(아니면 "Read access is allowed from inside
        // read-action only" 로 막힙니다).
        ApplicationManager.getApplication().runWriteIntentReadAction(() -> {
            try {
                doBuildLinkTabs();
            } catch (Throwable t) {
                // 조용히 실패하면 낡은 탭이 남아 "연결했는데 안 보인다"가 됩니다.
                // 알림은 띄우지 않고 로그로 남깁니다.
                LOG.warn("연결 탭을 다시 만들지 못했습니다", t);
            }
            return null;
        });
    }

    private void doBuildLinkTabs() {
        int keepIndex = tabs.getSelectedIndex();
        while (tabs.getTabCount() > FIRST_LINK_TAB) {
            tabs.removeTabAt(tabs.getTabCount() - 1);
        }
        Disposable old = linkScope;
        linkTabs.clear();
        linkScope = Disposer.newDisposable("WebSquareLinkTabs");
        Disposer.register(disposable, linkScope);

        // 붙인 파일만 탭으로 만듭니다. 연결은 마지막 '+ 연결' 탭에서 합니다.
        // 한 종류에 여러 개 붙었으면 파일 이름으로 구분합니다.
        for (WsLinks.Tab tab : WsLinks.tabs()) {
            if (!WsLinks.tabVisible(tab.id())) continue;
            List<VirtualFile> linked = new ArrayList<>();
            for (String path : WsLinks.linkedPaths(project, file.getPath(), tab.id())) {
                VirtualFile vf = WsOpen.find(path);
                if (vf != null && vf.isValid()) linked.add(vf);
            }
            for (VirtualFile vf : linked) {
                WsLinkTab panel = new WsLinkTab(project, file, tab, vf,
                        this::rebuildLinkTabs, linkScope);
                linkTabs.add(panel);
                String title = linked.size() == 1 ? tab.label() : vf.getNameWithoutExtension();
                tabs.addTab(title, null, panel.getComponent(),
                        tab.label() + " — " + WsLinkTab.relative(project, vf));
            }
        }

        WsLinkManagerPanel manager = new WsLinkManagerPanel(project, file, this::rebuildLinkTabs,
                linkState, this::openLinked);
        linkManager = manager;
        tabs.addTab("+ 연결", null, manager.getComponent(),
                "Controller·Service·Mapper·MyBatis 등 서버 쪽 파일 연결");

        // 자동 연결은 화면을 열 때 돌리지 않습니다. '+ 연결' 탭의 '자동 연결' 을
        // 누를 때만 돕니다. 프로젝트를 뒤지는 일이라 여는 것만으로 멈추면 안 됩니다.

        if (old != null) Disposer.dispose(old);
        if (keepIndex >= 0 && keepIndex < tabs.getTabCount()) {
            tabs.setSelectedIndex(keepIndex);
        }
    }

    /**
     * 호출 흐름에서 누른 자리로 갑니다. 그 파일이 연결 탭으로 열려 있으면 그 탭에서,
     * 아니면 IDE 편집기 탭으로 엽니다.
     */
    private void openLinked(@NotNull VirtualFile target, int offset) {
        for (int i = 0; i < linkTabs.size(); i++) {
            WsLinkTab tab = linkTabs.get(i);
            if (tab.file().equals(target) && FIRST_LINK_TAB + i < tabs.getTabCount()) {
                tabs.setSelectedIndex(FIRST_LINK_TAB + i);
                tab.moveTo(offset);
                return;
            }
        }
        new com.intellij.openapi.fileEditor.OpenFileDescriptor(project, target, Math.max(0, offset)).navigate(true);
    }

    /**
     * 탭 목록이 바뀌면 다시 만듭니다. 다시 만드는 동안은 Design 에 두고, 다 만든 뒤
     * 보던 탭으로 돌아갑니다: '+ 연결' 이면 '+ 연결' 로, 연결 탭이면 같은 파일의 탭으로
     * (그 파일을 해제했으면 '+ 연결' 로). 예전엔 늘 Design 에 남아 연결을 해제·체크할
     * 때마다 다른 탭으로 넘어갔습니다.
     */
    private void rebuildLinkTabs() {
        // nonModal 로 미룹니다. 자동 연결은 결과 대화상자를 띄우는데, 그 상자가
        // 떠 있는 동안 다시 만들면 에디터를 만드는 중에 막혀 탭이 반쯤 만들어진
        // 채로 남습니다. 그러면 '+ 연결' 에는 자동 연결 전에 읽은 낡은 패널이
        // 그대로 보입니다(연결했다는데 아무것도 없는 그 증상).
        ApplicationManager.getApplication().invokeLater(() -> {
            int selected = tabs.getSelectedIndex();
            boolean onManager = selected >= FIRST_LINK_TAB && selected == tabs.getTabCount() - 1;
            VirtualFile onFile = selected >= FIRST_LINK_TAB && selected - FIRST_LINK_TAB < linkTabs.size()
                    ? linkTabs.get(selected - FIRST_LINK_TAB).file() : null;
            if (selected >= FIRST_LINK_TAB) tabs.setSelectedIndex(TAB_DESIGN);
            buildLinkTabs();
            if (onManager || onFile != null) {
                int back = tabs.getTabCount() - 1;
                for (int i = 0; onFile != null && i < linkTabs.size(); i++) {
                    if (linkTabs.get(i).file().equals(onFile)) {
                        back = FIRST_LINK_TAB + i;
                        break;
                    }
                }
                if (back >= FIRST_LINK_TAB && back < tabs.getTabCount()) tabs.setSelectedIndex(back);
            }
        }, ModalityState.nonModal());
    }

    /**
     * Design 탭에서도 Ctrl+Z / Ctrl+Y 가 동작하게 합니다.
     *
     * JCEF 안에 포커스가 있으면 키 입력이 IdeEventQueue 에서 먼저 처리돼
     * 브라우저(CodeMirror)까지 가지 않습니다. 그래서 웹뷰 쪽 되돌리기는
     * 실행되지 않습니다.
     *
     * 키를 브라우저로 억지로 넘기는 대신 IDE 되돌리기를 씁니다. 웹뷰가 낸 편집
     * 하나가 WriteCommandAction 하나이므로 한 번에 그 편집만 되돌아가고,
     * 바뀐 문서가 웹뷰로 다시 내려가 화면이 따라옵니다. 웹뷰는 받은 변경을
     * 자기 되돌리기 기록에 넣지 않으므로 두 스택이 엉키지 않습니다.
     *
     * 단축키는 사용자 키맵에서 가져옵니다(바꿔 쓰는 사람도 그대로 동작).
     */
    private void installUndoRedo(@NotNull JComponent target) {
        ActionManager am = ActionManager.getInstance();
        register(target, am.getAction(IdeActions.ACTION_UNDO), true);
        register(target, am.getAction(IdeActions.ACTION_REDO), false);
    }

    private void register(@NotNull JComponent target, @Nullable AnAction source, boolean undo) {
        if (source == null) return;
        new DumbAwareAction() {
            @Override
            public void update(@NotNull AnActionEvent e) {
                // Design 탭에서는 웹뷰 안 편집기가 되돌릴 수도 있으므로 늘 켜 둡니다.
                if (tabs.getSelectedIndex() == TAB_DESIGN) {
                    e.getPresentation().setEnabled(true);
                    return;
                }
                UndoManager um = undoManager();
                e.getPresentation().setEnabled(um != null
                        && (undo ? um.isUndoAvailable(WsMultiTabEditor.this)
                        : um.isRedoAvailable(WsMultiTabEditor.this)));
            }

            @Override
            public @NotNull ActionUpdateThread getActionUpdateThread() {
                return ActionUpdateThread.EDT;
            }

            @Override
            public void actionPerformed(@NotNull AnActionEvent e) {
                if (tabs.getSelectedIndex() == TAB_DESIGN) {
                    // 웹뷰에 먼저 물어봅니다. 코드 편집기에 포커스가 있으면 거기서
                    // 되돌리고, 아니면 ideUndo 로 돌아와 아래 performUndo 가 돕니다.
                    designer.requestUndo(!undo);
                    return;
                }
                performUndo(!undo);
            }
        }.registerCustomShortcutSet(source.getShortcutSet(), target, disposable);
    }

    /** IDE 되돌리기. 이 편집기가 들고 있는 문서를 대상으로 합니다. */
    private void performUndo(boolean redo) {
        UndoManager um = undoManager();
        if (um == null) return;
        if (redo) {
            if (um.isRedoAvailable(this)) um.redo(this);
        } else {
            if (um.isUndoAvailable(this)) um.undo(this);
        }
    }

    private @Nullable UndoManager undoManager() {
        Project p = project;
        return p == null || p.isDisposed() ? null : UndoManager.getInstance(p);
    }

    /**
     * 에디터를 지금 보는 탭으로 옮깁니다.
     *
     * Script 탭은 자기 에디터를 가집니다. 문서는 Source 탭과 같은 것을 쓰므로
     * 편집·되돌리기·저장이 한 곳으로 모이고, 접힘만 탭마다 따로 남습니다.
     */
    private void showEditorFor(int index) {
        if (index == TAB_SCRIPT) script.refresh();
    }

    /** 웹뷰를 들고 있는 쪽. 개발자 도구를 열 때만 씁니다. */
    public @NotNull com.websquare.idea.web.WsDesignerPanel getDesigner() {
        return designer;
    }

    public void selectSourceTab() {
        tabs.setSelectedIndex(TAB_SOURCE);
    }

    @Override
    public @NotNull JComponent getComponent() {
        return tabs;
    }

    @Override
    public @Nullable JComponent getPreferredFocusedComponent() {
        int i = tabs.getSelectedIndex();
        if (i == TAB_SOURCE) return sourceEditor.getPreferredFocusedComponent();
        if (i == TAB_SCRIPT) return script.getPreferredFocusedComponent();
        if (i >= FIRST_LINK_TAB && i - FIRST_LINK_TAB < linkTabs.size()) {
            return linkTabs.get(i - FIRST_LINK_TAB).getPreferredFocusedComponent();
        }
        return designer.getPreferredFocusedComponent();
    }

    @Override
    public @NotNull String getName() {
        return "WebSquare";
    }

    @Override
    public void setState(@NotNull FileEditorState state) {
        if (state instanceof WsEditorState s) {
            if (s.tabIndex >= 0 && s.tabIndex < tabs.getTabCount()) {
                tabs.setSelectedIndex(s.tabIndex);
            }
            if (s.textState != null) sourceEditor.setState(s.textState);
        }
    }

    @Override
    public @NotNull FileEditorState getState(@NotNull FileEditorStateLevel level) {
        WsEditorState s = new WsEditorState();
        s.tabIndex = tabs.getSelectedIndex();
        s.textState = sourceEditor.getState(level);
        return s;
    }

    @Override
    public boolean isModified() {
        return sourceEditor.isModified();
    }

    @Override
    public boolean isValid() {
        return sourceEditor.isValid();
    }

    @Override
    public void addPropertyChangeListener(@NotNull PropertyChangeListener l) {
        sourceEditor.addPropertyChangeListener(l);
    }

    @Override
    public void removePropertyChangeListener(@NotNull PropertyChangeListener l) {
        sourceEditor.removePropertyChangeListener(l);
    }

    // ---------- TextEditor / NavigatableFileEditor 위임 ----------

    /**
     * 플랫폼 액션들이 실제로 쓰는 에디터. <b>항상 Source 탭의 것</b>을 넘깁니다.
     *
     * 한때 "지금 보고 있는 탭의 에디터" 를 넘기게 했는데, 그것이 느려짐의
     * 원인이었습니다. 플랫폼은 FileEditor 하나에 에디터 하나가 고정되어 있다고
     * 보고 데몬 분석·VCS 줄 상태 추적을 걸어 둡니다. 선택한 탭에 따라 다른
     * 에디터가 나오면 그 전제가 깨져 분석이 반복해서 다시 돌고, 로그에
     * "Highlighter is damaged" 가 쌓입니다.
     *
     * 연결 탭·Script 탭에서 자동완성·정의로 이동이 되는 것은 이것과 무관합니다.
     * 포커스가 있는 에디터가 스스로 데이터 컨텍스트를 제공하므로, 이 값을
     * 바꾸지 않아도 그 탭을 대상으로 동작합니다.
     */
    @Override
    public @NotNull com.intellij.openapi.editor.Editor getEditor() {
        return sourceEditor.getEditor();
    }

    @Override
    public boolean canNavigateTo(@NotNull Navigatable navigatable) {
        return sourceEditor.canNavigateTo(navigatable);
    }

    @Override
    public void navigateTo(@NotNull Navigatable navigatable) {
        // Script 탭에서 함수 정의로 가는 경우처럼, 가려는 자리가 이미 보고 있는
        // 탭 안이면 그 탭에서 옮깁니다. 여기서 Source 에디터에 포커스를 주면
        // 탭이 넘어가 버립니다.
        if (tabs.getSelectedIndex() == TAB_SCRIPT && script.navigateWithin(navigatable)) return;
        selectSourceTab();
        sourceEditor.navigateTo(navigatable);
    }

    @Override
    public @Nullable com.intellij.ide.structureView.StructureViewBuilder getStructureViewBuilder() {
        return sourceEditor.getStructureViewBuilder();
    }

    @Override
    public @NotNull VirtualFile getFile() {
        return file;
    }

    @Override
    public void dispose() {
        Disposer.dispose(disposable);
    }
}
