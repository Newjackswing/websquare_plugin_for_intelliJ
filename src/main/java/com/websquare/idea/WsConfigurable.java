package com.websquare.idea;

import com.intellij.openapi.fileChooser.FileChooserDescriptorFactory;
import com.intellij.openapi.options.Configurable;
import com.intellij.openapi.ui.TextFieldWithBrowseButton;
import com.intellij.ui.components.JBCheckBox;
import com.intellij.ui.components.JBLabel;
import com.intellij.ui.components.JBTextField;
import com.intellij.util.ui.FormBuilder;
import com.websquare.idea.js.WsJsApiService;
import com.websquare.idea.meta.WsMetaService;
import org.jetbrains.annotations.Nls;
import org.jetbrains.annotations.Nullable;

import javax.swing.*;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;

public class WsConfigurable implements Configurable {

    private TextFieldWithBrowseButton studioPath;
    private TextFieldWithBrowseButton cssPath;
    private JBTextField previewBaseUrl;
    private JBCheckBox autoRefresh;
    private JBLabel status;

    @Override
    public @Nls String getDisplayName() {
        return "WebSquare";
    }

    @Override
    public @Nullable JComponent createComponent() {
        studioPath = folderField("WebSquare Studio 폴더 선택",
                "WebSquareConfig.xml 과 API 문서가 들어 있는 폴더를 고르십시오."
                        + " 번들이 jar 로 남아 있어도 안쪽까지 찾습니다.");
        cssPath = folderField("CSS / 스킨 폴더 선택",
                "Design 탭 미리보기에 적용할 CSS 가 들어 있는 폴더입니다."
                        + " 비우면 프로젝트에서 자동으로 찾습니다.");

        previewBaseUrl = new JBTextField();
        autoRefresh = new JBCheckBox("Design 탭 자동 새로고침");
        status = new JBLabel(" ");
        status.setVerticalAlignment(SwingConstants.TOP);

        DocumentListener l = new DocumentListener() {
            public void insertUpdate(DocumentEvent e) { refresh(); }
            public void removeUpdate(DocumentEvent e) { refresh(); }
            public void changedUpdate(DocumentEvent e) { refresh(); }
        };
        studioPath.getTextField().getDocument().addDocumentListener(l);

        reset();

        return FormBuilder.createFormBuilder()
                .addLabeledComponent("WebSquare Studio 폴더", studioPath, 1, false)
                .addComponentToRightColumn(status, 1)
                .addSeparator(8)
                .addLabeledComponent("CSS / 스킨 폴더 (선택)", cssPath, 1, false)
                .addLabeledComponent("미리보기 서버 URL (선택)", previewBaseUrl, 1, false)
                .addComponent(autoRefresh, 1)
                .addComponentFillVertically(new JPanel(), 0)
                .getPanel();
    }

    private static TextFieldWithBrowseButton folderField(String title, String description) {
        TextFieldWithBrowseButton f = new TextFieldWithBrowseButton();
        f.addBrowseFolderListener(null,
                FileChooserDescriptorFactory.createSingleFolderDescriptor()
                        .withTitle(title)
                        .withDescription(description));
        return f;
    }

    /** 경로를 넣는 즉시 무엇을 찾았는지 보여줍니다. */
    private void refresh() {
        WsSettings probe = new WsSettings();
        probe.studioPath = studioPath.getText().trim();
        WsResource cfg = probe.findComponentConfig();
        WsResource tern = probe.findTernJson();

        StringBuilder sb = new StringBuilder("<html>");
        sb.append(row(cfg != null, "컴포넌트 정의",
                cfg != null ? cfg.label() : "WebSquareConfig.xml 을 찾지 못했습니다"));
        sb.append(row(tern != null, "JS API 정의",
                tern != null ? tern.label() : "WebSquare.json 을 찾지 못했습니다"));
        if (cfg == null && !probe.studioPath.isBlank()) {
            sb.append("<br/><font color='gray'>Eclipse 설치 폴더나 ")
                    .append("com.inswave.websquare.resource 번들 위치를 지정해 보십시오.</font>");
        }
        sb.append("</html>");
        status.setText(sb.toString());
    }

    private static String row(boolean ok, String name, String detail) {
        return (ok ? "<font color='#2e7d32'>OK</font> " : "<font color='red'>X</font> ")
                + name + " : " + escape(detail) + "<br/>";
    }

    private static String escape(String s) {
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }

    @Override
    public boolean isModified() {
        WsSettings s = WsSettings.getInstance();
        return !studioPath.getText().trim().equals(s.studioPath)
                || !cssPath.getText().trim().equals(s.cssPath)
                || !previewBaseUrl.getText().trim().equals(s.previewBaseUrl)
                || autoRefresh.isSelected() != s.autoRefreshDesign;
    }

    @Override
    public void apply() {
        WsSettings s = WsSettings.getInstance();
        s.studioPath = studioPath.getText().trim();
        s.cssPath = cssPath.getText().trim();
        s.previewBaseUrl = previewBaseUrl.getText().trim();
        s.autoRefreshDesign = autoRefresh.isSelected();
        WsMetaService.getInstance().invalidate();
        WsJsApiService.getInstance().invalidate();
        // 경로가 바뀌면 CSS 탐색 결과도 버립니다.
        com.websquare.idea.editor.WsCssResolver.clearCache();
        com.websquare.idea.lang.WsActionGotoHandler.clearCache();
        com.websquare.idea.lang.WsCssClassCache.clear();
    }

    @Override
    public void reset() {
        WsSettings s = WsSettings.getInstance();
        studioPath.setText(s.studioPath);
        cssPath.setText(s.cssPath);
        previewBaseUrl.setText(s.previewBaseUrl);
        autoRefresh.setSelected(s.autoRefreshDesign);
        refresh();
    }
}
