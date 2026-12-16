package com.websquare.idea.editor;

import com.intellij.openapi.Disposable;
import com.intellij.openapi.actionSystem.IdeActions;
import com.intellij.openapi.application.ReadAction;
import com.intellij.openapi.diagnostic.Logger;
import com.intellij.openapi.editor.Document;
import com.intellij.openapi.editor.Editor;
import com.intellij.openapi.editor.EditorFactory;
import com.intellij.openapi.editor.FoldRegion;
import com.intellij.openapi.editor.ScrollType;
import com.intellij.openapi.editor.event.DocumentEvent;
import com.intellij.openapi.editor.event.DocumentListener;
import com.intellij.openapi.fileEditor.OpenFileDescriptor;
import com.intellij.openapi.editor.ex.EditorEx;
import com.intellij.openapi.editor.ex.FoldingModelEx;
import com.intellij.openapi.project.Project;
import com.intellij.pom.Navigatable;
import com.intellij.openapi.util.Disposer;
import com.intellij.openapi.util.TextRange;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiFile;
import com.intellij.psi.PsiManager;
import com.intellij.psi.util.PsiTreeUtil;
import com.intellij.psi.xml.XmlTag;
import com.intellij.psi.xml.XmlText;
import com.intellij.ui.components.ActionLink;
import com.intellij.ui.components.JBLabel;
import com.intellij.ui.components.JBPanel;
import com.intellij.util.Alarm;
import com.intellij.util.ui.JBUI;
import com.websquare.idea.lang.WsScriptInjector;
import com.websquare.idea.lang.WsXmlUtil;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import javax.swing.JComponent;
import java.awt.BorderLayout;
import java.awt.FlowLayout;
import java.awt.event.ActionListener;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Script 탭 — {@code <script>} 본문만 보여 줍니다.
 *
 * <b>이 탭은 자기 에디터를 따로 가집니다.</b> 문서는 Source 탭과 같은 것을 쓰므로
 * 글을 옮겨 적지 않고, 들여쓰기가 바뀌거나 위치가 어긋날 일이 없습니다. 접힘은
 * Editor 마다 따로라서 여기서 접어도 Source 탭은 온전히 보입니다.
 *
 * <b>왜 {@link EditorFactory#createEditor} 인가.</b> 이렇게 만든 에디터에는
 * 데몬 분석도, VCS 줄 상태 추적도, 접기 패스도 붙지 않습니다. 그래서
 *
 * <ul>
 *   <li>같은 문서에 분석기가 둘이 되지 않아 편집이 느려지지 않습니다.</li>
 *   <li>접기 패스가 없으니 내가 접은 것을 플랫폼이 풀거나 지우지 않습니다.</li>
 * </ul>
 *
 * 한때 {@code PsiAwareTextEditorProvider} 로 만들어 보고, Source 탭의
 * 에디터를 빌려 접어도 보았으나, 둘 다 느렸습니다. 앞은 분석기가 둘이
 * 되어서, 뒤는 접기 패스와 서로를 계속 깨워서였습니다.
 *
 * 그 대신 데몬이 하는 일(실시간 검사 밑줄, 줄 끝 인라인 블레임)은 없습니다.
 * 우클릭 메뉴는 따로 붙여 두었습니다. 깃 블레임은 거터를 우클릭해
 * Annotate 로 켤 수 있습니다.
 */
public final class WsScriptTab implements Disposable {

    private static final Logger LOG = Logger.getInstance(WsScriptTab.class);

    private final Project project;
    private final VirtualFile file;
    private final Document document;
    private final Runnable showSource;
    private final JBPanel<?> root = new JBPanel<>(new BorderLayout());
    private final Alarm alarm;

    private @Nullable Editor editor;
    private final List<FoldRegion> folded = new ArrayList<>();

    /** 마지막으로 접었을 때의 script 블록 수. 값싼 검사로 PSI 훑기를 건너뜁니다. */
    private int shownBlocks = -1;
    /** 범위는 문서가 바뀌지 않으면 다시 재지 않습니다. */
    private long rangesStamp = -1;
    private List<TextRange> rangesCache = List.of();

    public WsScriptTab(@NotNull Project project,
                       @NotNull VirtualFile file,
                       @NotNull Document document,
                       @NotNull Runnable showSource,
                       @NotNull Disposable parent) {
        this.project = project;
        this.file = file;
        this.document = document;
        this.showSource = showSource;
        this.alarm = new Alarm(Alarm.ThreadToUse.SWING_THREAD, this);
        Disposer.register(parent, this);

        document.addDocumentListener(new DocumentListener() {
            @Override
            public void documentChanged(@NotNull DocumentEvent event) {
                // 되돌리기처럼 이 에디터 밖에서 문서가 바뀌면 화면이 묵은 채로
                // 남습니다(커서를 옮기면 비로소 보입니다). 바로 다시 그립니다.
                Editor e = editor;
                if (e != null && !e.isDisposed()) e.getContentComponent().repaint();
                alarm.cancelAllRequests();
                alarm.addRequest(WsScriptTab.this::onSettled, 400);
            }
        }, this);
    }

    public @NotNull JComponent getComponent() {
        return root;
    }

    public @Nullable JComponent getPreferredFocusedComponent() {
        Editor e = editor;
        return e == null ? root : e.getContentComponent();
    }

    /** 이 탭에서 플랫폼 액션이 대상으로 삼을 에디터. */
    public @Nullable Editor getEditor() {
        return editor;
    }

    /**
     * 탭을 열 때 호출합니다. 에디터는 여기서 처음 만듭니다 — 화면을 열 때
     * 만들면 쓰지도 않을 에디터 값을 치르게 됩니다.
     */
    public void refresh() {
        if (editor == null) {
            build();
            return;
        }
        onSettled();
        moveCaretIntoScript();
    }

    /**
     * 편집이 멎은 뒤. script 블록 <b>수</b>가 달라졌을 때만 다시 접습니다.
     *
     * 접은 범위는 편집에 따라 플랫폼이 알아서 움직입니다. 글자 위치가 달라졌다는
     * 이유로 다시 접거나 에디터를 다시 만들면 타이핑 중에 커서와 스크롤이 튑니다.
     */
    private void onSettled() {
        if (editor == null) return;
        int blocks = countBlocks(document.getImmutableCharSequence());
        if (blocks == shownBlocks) {
            refreshVisuals();
            return;
        }
        shownBlocks = blocks;
        if (scriptRanges().isEmpty()) {
            release();
            showMessage();
            return;
        }
        applyFolds();
    }

    /** 이 화면에 접어서 보여 줄 script 본문이 있는지. */
    public boolean hasScript() {
        return !scriptRanges().isEmpty();
    }

    private void build() {
        root.removeAll();
        try {
            if (scriptRanges().isEmpty()) {
                showMessage();
                return;
            }
            shownBlocks = countBlocks(document.getImmutableCharSequence());
            root.add(openEditor(), BorderLayout.CENTER);
        } catch (Throwable t) {
            LOG.warn("Script 탭을 만들지 못했습니다", t);
            showMessage();
            return;
        }
        root.revalidate();
        root.repaint();
    }

    private @NotNull JComponent openEditor() {
        Editor e = EditorFactory.getInstance().createEditor(document, project, file, false);
        editor = e;
        if (e instanceof EditorEx ex) {
            // 맨 에디터에는 기본 우클릭 메뉴가 붙지 않습니다. 직접 붙여 줍니다.
            ex.setContextMenuGroupId(IdeActions.GROUP_EDITOR_POPUP);
        }
        applyFolds();
        moveCaretIntoScript();
        return e.getComponent();
    }

    /** script 본문 밖을 접습니다. */
    private void applyFolds() {
        Editor e = editor;
        if (e == null) return;
        List<TextRange> ranges = scriptRanges();
        if (ranges.isEmpty()) return;

        int length = document.getTextLength();
        List<TextRange> hide = new ArrayList<>();
        int at = 0;
        for (TextRange r : ranges) {
            if (r.getStartOffset() > at) hide.add(new TextRange(at, r.getStartOffset()));
            at = Math.max(at, r.getEndOffset());
        }
        if (at < length) hide.add(new TextRange(at, length));
        hide.removeIf(r -> r.getLength() <= 0);

        FoldingModelEx model = e instanceof EditorEx ex ? ex.getFoldingModel() : null;
        e.getFoldingModel().runBatchFoldingOperation(() -> {
            clear();
            for (TextRange r : hide) {
                // 펼칠 수 없는 영역으로 만들어, 실수로 XML 전체가 드러나지 않게 합니다.
                FoldRegion region = model != null
                        ? model.createFoldRegion(r.getStartOffset(), r.getEndOffset(), " … ", null, true)
                        : e.getFoldingModel().addFoldRegion(r.getStartOffset(), r.getEndOffset(), " … ");
                if (region != null) {
                    region.setExpanded(false);
                    folded.add(region);
                }
            }
        });
    }

    /**
     * 접은 영역이 있는 에디터는 문서가 밖에서 바뀌면 보이는 줄 계산이 묵습니다.
     * 빈 배치 작업을 돌려 플랫폼이 다시 계산하고 다시 그리게 합니다.
     */
    private void refreshVisuals() {
        Editor e = editor;
        if (e == null || e.isDisposed() || folded.isEmpty()) return;
        e.getFoldingModel().runBatchFoldingOperation(() -> {
        });
    }

    private void clear() {
        Editor e = editor;
        if (e == null) {
            folded.clear();
            return;
        }
        for (FoldRegion region : folded) {
            if (region.isValid()) e.getFoldingModel().removeFoldRegion(region);
        }
        folded.clear();
    }

    /**
     * 플랫폼이 "이 파일 이 자리로 가"라고 할 때, 그 자리가 script 본문 안이면
     * 이 탭 안에서 옮기고 {@code true} 를 돌려줍니다. Source 탭으로 넘어가지
     * 않게 하려는 것입니다 — 같은 파일 안에서 함수 정의로 가는 경우입니다.
     */
    public boolean navigateWithin(@NotNull Navigatable navigatable) {
        Editor e = editor;
        if (e == null) return false;
        if (!(navigatable instanceof OpenFileDescriptor d)) return false;
        if (!file.equals(d.getFile())) return false;

        int offset = offsetOf(d);
        if (offset < 0) return false;
        List<TextRange> ranges = scriptRanges();
        boolean inside = false;
        for (TextRange r : ranges) {
            if (offset >= r.getStartOffset() && offset <= r.getEndOffset()) {
                inside = true;
                break;
            }
        }
        if (!inside) return false;

        e.getCaretModel().removeSecondaryCarets();
        e.getCaretModel().moveToOffset(offset);
        e.getSelectionModel().removeSelection();
        e.getScrollingModel().scrollToCaret(ScrollType.CENTER);
        return true;
    }

    /** 자리 정보가 줄·칸으로만 올 수도 있습니다. */
    private int offsetOf(@NotNull OpenFileDescriptor d) {
        if (d.getOffset() >= 0) return Math.min(d.getOffset(), document.getTextLength());
        int line = d.getLine();
        if (line < 0 || document.getLineCount() == 0) return -1;
        line = Math.min(line, document.getLineCount() - 1);
        int start = document.getLineStartOffset(line);
        int end = document.getLineEndOffset(line);
        return Math.min(start + Math.max(d.getColumn(), 0), end);
    }

    /** 커서가 script 밖에 있으면 본문 첫머리로 옮깁니다. */
    private void moveCaretIntoScript() {
        Editor e = editor;
        if (e == null) return;
        List<TextRange> ranges = scriptRanges();
        if (ranges.isEmpty()) return;
        int caret = e.getCaretModel().getOffset();
        for (TextRange r : ranges) {
            if (caret >= r.getStartOffset() && caret <= r.getEndOffset()) return;
        }
        e.getCaretModel().moveToOffset(ranges.get(0).getStartOffset());
        e.getScrollingModel().scrollToCaret(ScrollType.CENTER_UP);
    }

    private void showMessage() {
        root.removeAll();
        JBPanel<?> p = new JBPanel<>(new BorderLayout());
        p.setBorder(JBUI.Borders.empty(16));
        JBPanel<?> box = new JBPanel<>(new FlowLayout(FlowLayout.LEFT, JBUI.scale(8), JBUI.scale(4)));
        box.add(new JBLabel("<html>이 화면에는 편집할 <b>&lt;script&gt;</b> 본문이 없습니다.</html>"));
        ActionLink link = new ActionLink("Source 탭에서 보기", (ActionListener) e -> showSource.run());
        link.setToolTipText("XML 전체를 Source 탭에서 엽니다");
        box.add(link);
        p.add(box, BorderLayout.NORTH);
        root.add(p, BorderLayout.CENTER);
        root.revalidate();
        root.repaint();
    }

    /** {@code <script} 가 몇 번 나오는지. 구조가 바뀌었는지 가늠하는 값싼 척도입니다. */
    private static int countBlocks(@NotNull CharSequence text) {
        int n = 0;
        for (int i = indexOf(text, "<script", 0); i >= 0; i = indexOf(text, "<script", i + 7)) n++;
        return n;
    }

    /** script 본문의 범위들. CDATA 가 쪼개져 있으면 여러 개입니다. */
    private @NotNull List<TextRange> scriptRanges() {
        long stamp = document.getModificationStamp();
        if (stamp == rangesStamp) return rangesCache;
        rangesCache = ReadAction.compute(this::computeRanges);
        rangesStamp = stamp;
        return rangesCache;
    }

    /**
     * {@code <script} 가 나오는 자리만 PSI 로 확인합니다.
     *
     * 트리 전체를 훑으면({@code findChildrenOfType}) 큰 화면에서 눈에 띄게
     * 멈칫합니다. 글자에서 자리를 먼저 찾고 그 자리만 PSI 로 봅니다.
     */
    private @NotNull List<TextRange> computeRanges() {
        List<TextRange> out = new ArrayList<>();
        PsiFile psi = PsiManager.getInstance(project).findFile(file);
        if (psi == null || !WsXmlUtil.isWebSquareXml(psi)) return out;

        CharSequence text = document.getImmutableCharSequence();
        Set<XmlTag> seen = new LinkedHashSet<>();
        for (int at = indexOf(text, "<script", 0); at >= 0; at = indexOf(text, "<script", at + 7)) {
            PsiElement element = psi.findElementAt(at);
            XmlTag tag = PsiTreeUtil.getParentOfType(element, XmlTag.class, false);
            if (tag == null || !"script".equals(WsXmlUtil.localName(tag))) continue;
            if (tag.getAttributeValue("src") != null) continue;
            seen.add(tag);
        }
        for (XmlTag tag : seen) {
            for (XmlText part : PsiTreeUtil.findChildrenOfType(tag, XmlText.class)) {
                int base = part.getTextRange().getStartOffset();
                // 인젝터와 같은 함수를 씁니다. 본문을 문자열로 뜨지 않습니다.
                for (TextRange r : WsScriptInjector.nodeRanges(part)) {
                    out.add(r.shiftRight(base));
                }
            }
        }
        out.sort(Comparator.comparingInt(TextRange::getStartOffset));
        return out;
    }

    private static int indexOf(@NotNull CharSequence text, @NotNull String needle, int from) {
        int limit = text.length() - needle.length();
        outer:
        for (int i = Math.max(from, 0); i <= limit; i++) {
            for (int k = 0; k < needle.length(); k++) {
                if (text.charAt(i + k) != needle.charAt(k)) continue outer;
            }
            return i;
        }
        return -1;
    }

    private void release() {
        Editor e = editor;
        editor = null;
        folded.clear();
        shownBlocks = -1;
        if (e != null && !e.isDisposed()) {
            EditorFactory.getInstance().releaseEditor(e);
        }
    }

    @Override
    public void dispose() {
        release();
    }
}
