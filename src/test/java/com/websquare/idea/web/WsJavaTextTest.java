package com.websquare.idea.web;

import org.junit.Test;

import java.util.List;
import java.util.Map;

import static org.junit.Assert.*;

public class WsJavaTextTest {

    private static final String CONTROLLER = """
            package com.acme.user.web;

            @Controller
            @RequestMapping("/user")
            public class UserController {
                // 주석 안의 userService.fake() 는 무시
                @Resource(name = "userService")
                private UserService userService;
                private final CodeService codeService;

                public UserController(CodeService codeService) { this.codeService = codeService; }

                @RequestMapping(value = "/selectUserList.do", method = RequestMethod.POST)
                @ResponseBody
                public Map<String, Object> selectUserList(@RequestBody Map<String, Object> param,
                                                          @RequestParam(value = "x", required = false) String x) throws Exception {
                    String s = "userService.notACall()";
                    List<Map> list = userService.selectUserList(param);
                    helper(param);
                    return Map.of("data", list);
                }

                private void helper(Map p) {
                    this.codeService.selectCodes(p);
                }

                @PostMapping("/saveUser.do")
                public void saveUser(Map p) {
                    userService.saveUser(p);
                    Runnable r = () -> { userService.inLambda(); };
                }
            }
            """;

    @Test
    public void methodsFindsBodiesAndSkipsCallsAndAnnotations() {
        List<WsJavaText.Method> ms = WsJavaText.methods(CONTROLLER);
        assertEquals(List.of("UserController", "selectUserList", "helper", "saveUser"),
                ms.stream().map(WsJavaText.Method::name).toList());
    }

    @Test
    public void methodAfterMappingAnnotation() {
        int at = CONTROLLER.indexOf("@RequestMapping(value");
        WsJavaText.Method m = WsJavaText.methodAfter(CONTROLLER, at);
        assertNotNull(m);
        assertEquals("selectUserList", m.name());
        assertEquals(CONTROLLER.indexOf("selectUserList(@RequestBody"), m.nameOffset());
    }

    @Test
    public void classLevelMappingIsNotAMethodMapping() {
        int at = CONTROLLER.indexOf("@RequestMapping(\"/user\")");
        assertNull(WsJavaText.methodAfter(CONTROLLER, at));
    }

    @Test
    public void callsInBodyByFieldType() {
        Map<String, String> types = WsJavaText.varTypes(CONTROLLER);
        assertEquals("UserService", types.get("userService"));
        assertEquals("CodeService", types.get("codeService"));
        WsJavaText.Method m = WsJavaText.findMethod(CONTROLLER, "selectUserList");
        List<WsJavaText.Call> calls = WsJavaText.callsIn(CONTROLLER, m.bodyStart(), m.bodyEnd(), types,
                t -> t.endsWith("Service"));
        assertEquals(1, calls.size());
        assertEquals("UserService", calls.get(0).type());
        assertEquals("selectUserList", calls.get(0).method());

        List<WsJavaText.Method> local = WsJavaText.localCallsIn(CONTROLLER, m);
        assertEquals(List.of("helper"), local.stream().map(WsJavaText.Method::name).toList());
        WsJavaText.Method h = local.get(0);
        List<WsJavaText.Call> viaHelper = WsJavaText.callsIn(CONTROLLER, h.bodyStart(), h.bodyEnd(), types,
                t -> t.endsWith("Service"));
        assertEquals("CodeService#selectCodes", viaHelper.get(0).type() + "#" + viaHelper.get(0).method());
    }

    private static final String DAO_CONST = """
            package com.acme.user.dao;

            @Repository("userDAO")
            public class UserDAO extends BaseDAO {
                private static final String NAMESPACE = "com.acme.user.mapper.UserMapper.";
                private static final String NS2 = "com.acme.user.mapper.UserMapper";
                private static final String FULL = NS2 + ".selectAll";

                public List<Map> selectUserList(Map p) {
                    return sqlSession.selectList(NAMESPACE + "selectUserList", p);
                }
                public int saveUser(Map p) {
                    getSqlSession().insert(NS2 + "." + "insertUser", p);
                    return update(this.NAMESPACE + "updateUser", p);
                }
                public Object byLiteral(Map p) {
                    return sqlSession.selectOne("com.acme.user.mapper.UserMapper.selectOne", p);
                }
                public Object byFull() { return queryForList(FULL); }
                public Object byOther() { return selectList(Names.CODE_NS + "selectCodes"); }
                public Object byParent() { return selectList(BASE_NS + "selectBase"); }
                public Object byGetter() { return selectList(getNamespace() + "selectG"); }
                public Object byClassName() { return selectList(UserMapper.class.getName() + ".selectC"); }
                public Object notSql(Map p) { p.put("key", "v"); log.debug("selectList " + p); return null; }
                public Object unknown(String id) { return selectList(id, null); }
                protected String getNamespace() { return "ns.Getter."; }
            }
            """;

    private static java.util.function.Function<String, String> resolver(String text, Map<String, String> extra) {
        Map<String, String> exprs = WsJavaText.stringExprs(text);
        return name -> exprs.containsKey(name) ? exprs.get(name) : extra.get(name);
    }

    private static List<String> sqlIds(String method, Map<String, String> extra) {
        WsJavaText.Method m = WsJavaText.findMethod(DAO_CONST, method);
        assertNotNull(method, m);
        return WsJavaText.sqlCallsIn(DAO_CONST, m, resolver(DAO_CONST, extra)).stream()
                .map(WsJavaText.SqlCall::sqlId).toList();
    }

    @Test
    public void namespaceConstantPlusId() {
        assertEquals(List.of("com.acme.user.mapper.UserMapper.selectUserList"), sqlIds("selectUserList", Map.of()));
    }

    @Test
    public void constantWithoutDotAndThisPrefix() {
        assertEquals(List.of("com.acme.user.mapper.UserMapper.insertUser",
                "com.acme.user.mapper.UserMapper.updateUser"), sqlIds("saveUser", Map.of()));
    }

    @Test
    public void plainStringLiteral() {
        assertEquals(List.of("com.acme.user.mapper.UserMapper.selectOne"), sqlIds("byLiteral", Map.of()));
    }

    @Test
    public void constantMadeOfConstants() {
        assertEquals(List.of("com.acme.user.mapper.UserMapper.selectAll"), sqlIds("byFull", Map.of()));
    }

    @Test
    public void otherClassAndParentAndGetterAndClassName() {
        Map<String, String> extra = Map.of(
                "Names.CODE_NS", "\"com.acme.code.CodeMapper.\"",
                "BASE_NS", "\"base.\"",
                "UserMapper.class", "\"com.acme.user.mapper.UserMapper\"");
        assertEquals(List.of("com.acme.code.CodeMapper.selectCodes"), sqlIds("byOther", extra));
        assertEquals(List.of("base.selectBase"), sqlIds("byParent", extra));
        assertEquals(List.of("ns.Getter.selectG"), sqlIds("byGetter", extra));
        assertEquals(List.of("com.acme.user.mapper.UserMapper.selectC"), sqlIds("byClassName", extra));
    }

    @Test
    public void ignoresNonSqlAndUnknownArguments() {
        assertEquals(List.of(), sqlIds("notSql", Map.of()));
        assertEquals(List.of(), sqlIds("unknown", Map.of()));
    }

    @Test
    public void typeHelpers() {
        assertEquals("com.acme.user.dao", WsJavaText.packageOf(DAO_CONST));
        assertEquals("BaseDAO", WsJavaText.superclassOf(DAO_CONST, "UserDAO"));
        assertFalse(WsJavaText.isInterface(DAO_CONST, "UserDAO"));
        String mapper = "package a.b;\n@Mapper\npublic interface UserMapper {\n"
                + "    List<Map> selectUserList(Map p);\n    int insertUser(@Param(\"p\") Map p);\n}\n";
        assertTrue(WsJavaText.isInterface(mapper, "UserMapper"));
        assertEquals(mapper.indexOf("insertUser"), WsJavaText.declarationOffset(mapper, "insertUser"));
        assertEquals(-1, WsJavaText.declarationOffset(mapper, "nothing"));
    }

    @Test
    public void declarationOffsetIgnoresReturnCalls() {
        String text = "class A { int x() { return foo(1); } int foo(int a); }";
        assertEquals(text.indexOf("foo(int"), WsJavaText.declarationOffset(text, "foo"));
    }

    private static final String MAPPER_XML = """
            <?xml version="1.0" encoding="UTF-8"?>
            <!DOCTYPE mapper PUBLIC "-//mybatis.org//DTD Mapper 3.0//EN" "http://mybatis.org/dtd/mybatis-3-mapper.dtd">
            <mapper namespace="com.acme.user.mapper.UserMapper">
                <!-- <select id="selectUserList"> 옛것 -->
                <select id="selectUserList" resultType="map">SELECT 1</select>
                <insert id = 'insertUser'>INSERT</insert>
            </mapper>
            """;

    @Test
    public void mapperXmlMatching() {
        assertEquals("com.acme.user.mapper.UserMapper", WsJavaText.namespaceOf(MAPPER_XML));
        int real = MAPPER_XML.indexOf("<select id=\"selectUserList\" resultType");
        int[] exact = WsJavaText.match(MAPPER_XML, "com.acme.user.mapper.UserMapper.selectUserList");
        assertArrayEquals(new int[]{real, 3}, exact);
        int[] moved = WsJavaText.match(MAPPER_XML, "old.pkg.UserMapper.insertUser");
        assertNotNull(moved);
        assertEquals(2, moved[1]);
        assertNull(WsJavaText.match(MAPPER_XML, "com.acme.user.mapper.OtherMapper.selectUserList"));
        assertNull(WsJavaText.match(MAPPER_XML, "com.acme.user.mapper.UserMapper.missing"));
    }

    @Test
    public void ibatisSqlMap() {
        String noNs = "<sqlMap><select id=\"user.selectList\">x</select><select id=\"plain\">y</select></sqlMap>";
        assertEquals(2, WsJavaText.match(noNs, "user.selectList")[1]);
        assertEquals(1, WsJavaText.match(noNs, "plain")[1]);
        String withNs = "<sqlMap namespace=\"user\"><select id=\"selectList\">x</select></sqlMap>";
        assertEquals(3, WsJavaText.match(withNs, "user.selectList")[1]);
    }

    @Test
    public void splitSqlId() {
        assertArrayEquals(new String[]{"a.b.C", "id"}, WsJavaText.splitSqlId("a.b.C.id"));
        assertArrayEquals(new String[]{null, "id"}, WsJavaText.splitSqlId("id"));
    }
}
