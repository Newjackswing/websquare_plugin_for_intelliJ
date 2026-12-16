package com.websquare.idea.web;

import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 인덱스(파일 이름·낱말)까지 쓰는 실제 흐름. 작은 가짜 프로젝트를 만들어 따라갑니다.
 */
public class WsCallChainTest extends BasePlatformTestCase {

    private VirtualFile screen;

    @Override
    protected void setUp() throws Exception {
        super.setUp();
        screen = myFixture.addFileToProject("web/ui/user.xml", """
                <?xml version="1.0" encoding="UTF-8"?>
                <html xmlns="http://www.w3.org/1999/xhtml" xmlns:ev="http://www.w3.org/2001/xml-events"
                      xmlns:w2="http://www.inswave.com/websquare" xmlns:xf="http://www.w3.org/2002/xforms">
                <head>
                  <xf:model>
                    <xf:submission id="sbm_list" ref="" action="/user/selectUserList.do" method="post"/>
                    <xf:submission id="sbm_save" ref="" action="/user/saveUser.do?x=1" method="post"/>
                    <xf:submission id="sbm_code" ref="" action="/code/selectCodes.do" method="post"/>
                    <xf:submission id="sbm_none" ref="" action="/nothing/here.do" method="post"/>
                    <xf:submission id="sbm_dyn" ref="" action="" method="post"/>
                  </xf:model>
                </head>
                <body/>
                </html>
                """).getVirtualFile();

        myFixture.addFileToProject("java/com/acme/user/UserController.java", """
                package com.acme.user;

                @Controller
                @RequestMapping("/user")
                public class UserController {
                    @Resource(name = "userService")
                    private UserService userService;

                    @RequestMapping(value = "/selectUserList.do")
                    public Map selectUserList(@RequestBody Map param) {
                        return userService.selectUserList(param);
                    }

                    @PostMapping("/saveUser.do")
                    public void saveUser(Map p) {
                        check(p);
                    }

                    private void check(Map p) { userService.saveUser(p); }
                }
                """);
        myFixture.addFileToProject("java/com/acme/user/UserService.java", """
                package com.acme.user;
                public interface UserService {
                    Map selectUserList(Map p);
                    void saveUser(Map p);
                }
                """);
        myFixture.addFileToProject("java/com/acme/user/UserServiceImpl.java", """
                package com.acme.user;
                @Service("userService")
                public class UserServiceImpl implements UserService {
                    @Resource private UserDAO userDAO;
                    @Autowired private CodeMapper codeMapper;

                    public Map selectUserList(Map p) {
                        codeMapper.selectCodes(p);
                        return userDAO.selectUserList(p);
                    }
                    public void saveUser(Map p) { userDAO.saveUser(p); }
                }
                """);
        myFixture.addFileToProject("java/com/acme/common/BaseDAO.java", """
                package com.acme.common;
                public abstract class BaseDAO {
                    protected static final String ROOT = "com.acme.";
                }
                """);
        myFixture.addFileToProject("java/com/acme/user/UserDAO.java", """
                package com.acme.user;
                @Repository
                public class UserDAO extends BaseDAO {
                    private static final String NAMESPACE = ROOT + "user.UserMapper.";

                    public Map selectUserList(Map p) {
                        return sqlSession.selectList(NAMESPACE + "selectUserList", p);
                    }
                    public void saveUser(Map p) {
                        sqlSession.insert("com.acme.user.UserMapper.insertUser", p);
                        sqlSession.update(NAMESPACE + "missingQuery", p);
                    }
                }
                """);
        myFixture.addFileToProject("java/com/acme/code/CodeMapper.java", """
                package com.acme.code;
                @Mapper
                public interface CodeMapper {
                    List<Map> selectCodes(Map p);
                }
                """);
        myFixture.addFileToProject("java/com/acme/code/CodeController.java", """
                package com.acme.code;
                @RestController
                public class CodeController {
                    private final CodeService codeService;
                    public CodeController(CodeService codeService) { this.codeService = codeService; }
                    @GetMapping("/code/selectCodes")
                    public List selectCodes() { return codeService.selectCodes(null); }
                }
                """);
        myFixture.addFileToProject("java/com/acme/code/CodeService.java", """
                package com.acme.code;
                @Service
                public class CodeService {
                    @Autowired CodeMapper codeMapper;
                    public List selectCodes(Map p) { return codeMapper.selectCodes(p); }
                }
                """);
        myFixture.addFileToProject("resources/mapper/UserMapper.xml", """
                <?xml version="1.0" encoding="UTF-8"?>
                <mapper namespace="com.acme.user.UserMapper">
                    <select id="selectUserList" resultType="map">SELECT * FROM USERS</select>
                    <insert id="insertUser">INSERT INTO USERS VALUES (1)</insert>
                </mapper>
                """);
        myFixture.addFileToProject("resources/mapper/CodeMapper.xml", """
                <?xml version="1.0" encoding="UTF-8"?>
                <mapper namespace="com.acme.code.CodeMapper">
                    <select id="selectCodes" resultType="map">SELECT * FROM CODES</select>
                </mapper>
                """);
    }

    /** 노드를 "들여쓰기 종류 라벨 [!note]" 줄로 펼칩니다. */
    private static List<String> lines(WsCallChain.Flow flow) {
        List<String> out = new ArrayList<>();
        for (String n : flow.notes()) out.add("! " + n);
        for (WsCallChain.Node node : flow.roots()) walk(node, 0, out);
        return out;
    }

    private static void walk(WsCallChain.Node n, int depth, List<String> out) {
        out.add("  ".repeat(depth) + n.kind() + " " + n.label() + (n.file() == null ? " [no file]" : "")
                + (n.note() == null ? "" : " [!" + n.note() + "]"));
        for (WsCallChain.Node c : n.children()) walk(c, depth + 1, out);
    }

    public void testFlows() {
        List<WsCallChain.Submission> subs = WsCallChain.submissions(getProject(), screen);
        assertEquals(4, subs.size());
        assertEquals("/user/saveUser.do", subs.get(1).action());
        List<WsCallChain.Flow> flows = WsCallChain.flows(getProject(), subs);

        assertEquals(List.of(
                "controller UserController.selectUserList()",
                "  service UserService.selectUserList()",
                "    serviceImpl UserServiceImpl.selectUserList()",
                "      mapper CodeMapper.selectCodes()",
                "        mybatis com.acme.code.CodeMapper.selectCodes  (CodeMapper.xml)",
                "      mapper UserDAO.selectUserList()",
                "        mybatis com.acme.user.UserMapper.selectUserList  (UserMapper.xml)"
        ), lines(flows.get(0)));

        assertEquals(List.of(
                "controller UserController.saveUser()",
                "  service UserService.saveUser()",
                "    serviceImpl UserServiceImpl.saveUser()",
                "      mapper UserDAO.saveUser()",
                "        mybatis com.acme.user.UserMapper.insertUser  (UserMapper.xml)",
                "        mybatis com.acme.user.UserMapper.missingQuery [no file] [!매퍼 XML 에서 찾지 못했습니다]"
        ), lines(flows.get(1)));

        assertEquals(List.of(
                "controller CodeController.selectCodes()",
                "  service CodeService.selectCodes()",
                "    mapper CodeMapper.selectCodes()",
                "      mybatis com.acme.code.CodeMapper.selectCodes  (CodeMapper.xml)"
        ), lines(flows.get(2)));

        List<String> none = lines(flows.get(3));
        assertEquals(1, none.size());
        assertTrue(none.get(0), none.get(0).startsWith("! Controller 를 찾지 못했습니다"));

        // 누르면 가는 자리: 쿼리 태그와 메서드 이름
        WsCallChain.Node sql = flows.get(0).roots().get(0).children().get(0).children().get(0).children().get(1).children().get(0);
        String xml = WsAutoLink.textOf(sql.file());
        assertTrue(xml.startsWith("<select id=\"selectUserList\"", sql.offset()));
        WsCallChain.Node ctrl = flows.get(0).roots().get(0);
        assertTrue(WsAutoLink.textOf(ctrl.file()).startsWith("selectUserList(@RequestBody", ctrl.offset()));
    }

    public void testAutoLinkFilesByKind() {
        WsAutoLink.Result r = WsAutoLink.run(getProject(), screen);
        Map<String, List<VirtualFile>> found = r.found();
        assertEquals(List.of("UserController.java", "CodeController.java"), names(found.get("controller")));
        assertEquals(List.of("UserService.java", "CodeService.java"), names(found.get("service")));
        assertEquals(List.of("UserServiceImpl.java"), names(found.get("serviceImpl")));
        assertEquals(List.of("CodeMapper.java", "UserDAO.java"), names(found.get("mapper")));
        assertEquals(List.of("CodeMapper.xml", "UserMapper.xml"), names(found.get("mybatis")));
        assertEquals("/code/selectCodes.do\n/nothing/here.do\n/user/saveUser.do\n/user/selectUserList.do", r.signature());
        assertTrue(String.join("\n", r.notes()), r.notes().stream().anyMatch(n -> n.startsWith("sbm_none")));
    }

    /** + 연결 화면을 그려 봅니다(예외 없이 그려지는지, 그리고 눈으로 볼 그림). */
    public void testPanelRenders() throws Exception {
        String screenPath = screen.getPath();
        String ctrl = myFixture.findFileInTempDir("java/com/acme/user/UserController.java").getPath();
        WsLinks.addLink(getProject(), screenPath, "controller", ctrl);
        WsLinks.addLink(getProject(), screenPath, "service", "/nowhere/Deleted.java");
        WsLinks.markAutoTried(getProject(), screenPath, "/user/old.do\n/user/selectUserList.do");

        com.websquare.idea.editor.WsLinkManagerPanel.State state = new com.websquare.idea.editor.WsLinkManagerPanel.State();
        List<WsCallChain.Submission> subs = WsCallChain.submissions(getProject(), screen);
        java.lang.reflect.Field flows = state.getClass().getDeclaredField("flows");
        flows.setAccessible(true);
        flows.set(state, WsCallChain.flows(getProject(), subs));
        java.lang.reflect.Field cur = state.getClass().getDeclaredField("currentSignature");
        cur.setAccessible(true);
        cur.set(state, WsCallChain.signature(subs));

        List<String> clicked = new ArrayList<>();
        com.websquare.idea.editor.WsLinkManagerPanel panel = new com.websquare.idea.editor.WsLinkManagerPanel(
                getProject(), screen, () -> { }, state, (f, off) -> clicked.add(f.getName() + "@" + off));
        javax.swing.JComponent c = panel.getComponent();
        c.setSize(1100, 1500);
        layout(c);
        String out = System.getProperty("ws.panelShot");
        if (out != null) {
            java.awt.image.BufferedImage img = new java.awt.image.BufferedImage(1100, 1500, java.awt.image.BufferedImage.TYPE_INT_RGB);
            java.awt.Graphics2D g = img.createGraphics();
            c.printAll(g);
            g.dispose();
            javax.imageio.ImageIO.write(img, "png", new java.io.File(out));
        }
        // 흐름의 이름 링크를 눌러 봅니다
        com.intellij.ui.components.ActionLink link = findLink(c, "UserDAO.selectUserList()");
        assertNotNull(link);
        link.doClick();
        assertEquals(1, clicked.size());
        assertTrue(clicked.get(0), clicked.get(0).startsWith("UserDAO.java@"));
        assertNotNull(findLink(c, "없는 것 모두 해제"));
        assertNotNull(findLabelContaining(c, "빠짐: /user/old.do"));
    }

    private static void layout(java.awt.Component c) {
        c.doLayout();
        if (c instanceof java.awt.Container k) for (java.awt.Component ch : k.getComponents()) layout(ch);
    }

    private static com.intellij.ui.components.ActionLink findLink(java.awt.Component c, String text) {
        if (c instanceof com.intellij.ui.components.ActionLink l && text.equals(l.getText())) return l;
        if (c instanceof java.awt.Container k) for (java.awt.Component ch : k.getComponents()) {
            var r = findLink(ch, text);
            if (r != null) return r;
        }
        return null;
    }

    private static javax.swing.JLabel findLabelContaining(java.awt.Component c, String text) {
        if (c instanceof javax.swing.JLabel l && l.getText() != null && l.getText().contains(text)) return l;
        if (c instanceof java.awt.Container k) for (java.awt.Component ch : k.getComponents()) {
            var r = findLabelContaining(ch, text);
            if (r != null) return r;
        }
        return null;
    }

    private static List<String> names(List<VirtualFile> files) {
        assertNotNull(files);
        return files.stream().map(VirtualFile::getName).toList();
    }

    public void testRelativeStorageAndMigration() {
        String screenPath = screen.getPath();
        String target = myFixture.findFileInTempDir("java/com/acme/user/UserController.java").getPath();

        // 예전 판: IDE 전역, 절대경로
        WsViewStore.getInstance().put("link:controller|" + screenPath, "[\"" + target + "\"]");
        try {
            assertEquals(List.of(target), WsLinks.linkedPaths(getProject(), screenPath, "controller"));
            String rel = WsLinks.toStored(getProject(), screenPath);
            String stored = WsLinkStore.getInstance(getProject()).get("link:controller|" + rel);
            assertNotNull(stored);
            assertFalse(stored, stored.contains(WsLinks.toAbsolute(getProject(), "")));
            // 원래 것은 남깁니다
            assertNotNull(WsViewStore.getInstance().get("link:controller|" + screenPath));

            // 끊은 뒤 예전 값이 되살아나지 않아야 합니다
            WsLinks.removeLink(getProject(), screenPath, "controller", target);
            assertEquals(List.of(), WsLinks.linkedPaths(getProject(), screenPath, "controller"));
        } finally {
            WsViewStore.getInstance().put("link:controller|" + screenPath, null);
        }
    }
}
