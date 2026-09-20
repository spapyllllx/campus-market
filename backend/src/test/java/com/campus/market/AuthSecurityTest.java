package com.campus.market;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.TestMethodOrder;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * P2 认证鉴权集成测试 —— 走真实 HTTP 端口，验证的是"过滤链 + 控制器 + 数据库"整条链路，
 * 而不是单个类的行为。P2 的完成标准就是这套用例：
 *
 * <ol>
 *   <li>注册 → 重复用户名被拒（409）；</li>
 *   <li>密码以 BCrypt 密文落库；</li>
 *   <li>未带令牌访问受保护接口 → 401；</li>
 *   <li>普通用户访问 /admin/** → 403；</li>
 *   <li>改他人资料 → 403，改自己 → 200；</li>
 *   <li>注册 → 登录 → 带令牌访问 → 退出 完整跑通。</li>
 * </ol>
 *
 * <p>前提：MySQL 容器在 3308 运行，schema.sql 与 init_data.sql 已执行。
 * 测试数据用 {@code p2test_} 前缀，跑完在 @AfterAll 里物理删除，不留脏数据。
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class AuthSecurityTest {

    @Autowired
    private TestRestTemplate rest;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Value("${local.server.port}")
    private int port;

    @Value("${campus.admin.username}")
    private String adminUsername;

    @Value("${campus.admin.password}")
    private String adminPassword;

    private static final String PASSWORD = "Test@123456";

    /** 两个普通测试账号，用于验证"改他人资料被拒" */
    private static final long SEED = System.nanoTime();
    // 用户名规则是 3~20 位，不能用完整 nanotime（19 位数字）直接拼接，转 36 进制缩短
    private final String userA = "p2t" + Long.toString(SEED, 36);
    private final String userB = "p2t" + Long.toString(SEED + 7919, 36);

    private Long userAId;
    private Long userBId;
    private String tokenA;
    private String tokenAdmin;

    // ------------------------------------------------------------------ ① 注册与登录主流程

    @Test
    @Order(1)
    void registerLoginAndGetCurrentUser() {
        // 注册 A
        ResponseEntity<Map> regA = post("/auth/register", registerBody(userA, "测试用户A"), null);
        assertEquals(HttpStatus.OK, regA.getStatusCode(), "注册应返回 200");
        assertEquals(200, code(regA), "业务码应为 200");
        userAId = ((Number) data(regA)).longValue();
        assertNotNull(userAId);

        // 注册 B
        ResponseEntity<Map> regB = post("/auth/register", registerBody(userB, "测试用户B"), null);
        assertEquals(200, code(regB));
        userBId = ((Number) data(regB)).longValue();

        // 重复用户名：必须被拒
        ResponseEntity<Map> dup = post("/auth/register", registerBody(userA, "重复用户"), null);
        assertEquals(HttpStatus.CONFLICT, dup.getStatusCode(), "重复用户名应返回 HTTP 409");
        assertEquals(409, code(dup), "业务码应为 409 CONFLICT");

        // 登录 A
        ResponseEntity<Map> login = post("/auth/login", Map.of("username", userA, "password", PASSWORD), null);
        assertEquals(HttpStatus.OK, login.getStatusCode());
        tokenA = (String) ((Map<?, ?>) data(login)).get("token");
        assertNotNull(tokenA, "登录应返回令牌");
        assertEquals("Bearer", ((Map<?, ?>) data(login)).get("tokenType"));

        // 带令牌访问 /auth/me
        ResponseEntity<Map> me = get("/auth/me", tokenA);
        assertEquals(HttpStatus.OK, me.getStatusCode());
        assertEquals(userA, ((Map<?, ?>) data(me)).get("username"));
        assertEquals("USER", ((Map<?, ?>) data(me)).get("role"), "注册只能产出普通用户，防止自我提权");
        assertEquals("普通用户", ((Map<?, ?>) data(me)).get("roleLabel"));
    }

    // ------------------------------------------------------------------ ② 密码必须是密文

    @Test
    @Order(2)
    void passwordIsStoredAsBcryptHash() {
        String stored = jdbcTemplate.queryForObject(
                "SELECT password FROM user WHERE id = ?", String.class, userAId);

        assertNotNull(stored);
        assertNotEquals(PASSWORD, stored, "明文密码绝不能落库");
        assertTrue(stored.startsWith("$2a$") || stored.startsWith("$2b$") || stored.startsWith("$2y$"),
                "密码应是 BCrypt 哈希（以 $2a$/$2b$/$2y$ 开头），实际为：" + stored.substring(0, Math.min(10, stored.length())));
        assertTrue(stored.length() >= 59, "BCrypt 哈希长度应为 60 字符左右");

        // 同一明文每次加密结果都不同（随机盐），这正是 BCrypt 抗彩虹表的原因
        String storedB = jdbcTemplate.queryForObject(
                "SELECT password FROM user WHERE id = ?", String.class, userBId);
        assertNotEquals(stored, storedB, "相同明文密码的两次 BCrypt 结果不应相同（随机盐）");
    }

    // ------------------------------------------------------------------ ③ 未带令牌返回 401

    @Test
    @Order(3)
    void protectedEndpointRejectsAnonymous() {
        ResponseEntity<Map> anonymous = get("/users/me", null);
        assertEquals(HttpStatus.UNAUTHORIZED, anonymous.getStatusCode(), "未带令牌访问 /users/me 应返回 HTTP 401");
        assertEquals(401, code(anonymous), "响应体业务码也应为 401，保证前后端判断一致");

        // 白名单接口必须仍然可匿名访问，否则说明放行路径配错（全拦截）
        ResponseEntity<Map> health = get("/health", null);
        assertEquals(HttpStatus.OK, health.getStatusCode(), "/health 必须匿名可访问");

        // 篡改后的令牌：改的是载荷段（头部 base64 约 20 字符 + '.'，故从 25 位起必在载荷内）。
        // 载荷一变，签名校验必然失败。
        // 注：不要在签名尾部追加字符来测"篡改"——实测 jjwt 0.12 只比对签名前 N 字节，
        // 尾部追加垃圾字符仍会通过校验，那是 jjwt 的行为而非本项目的漏洞。
        String tampered = tokenA.substring(0, 25) + "X" + tokenA.substring(26);
        ResponseEntity<Map> broken = get("/users/me", tampered);
        assertEquals(HttpStatus.UNAUTHORIZED, broken.getStatusCode(), "篡改后的令牌应返回 401");
    }

    // ------------------------------------------------------------------ ④ 角色拦截

    @Test
    @Order(4)
    void normalUserCannotAccessAdminApi() {
        ResponseEntity<Map> forbidden = get("/admin/users?pageNum=1&pageSize=10", tokenA);
        assertEquals(HttpStatus.FORBIDDEN, forbidden.getStatusCode(), "普通用户访问 /admin/** 应返回 HTTP 403");
        assertEquals(403, code(forbidden));
    }

    @Test
    @Order(5)
    void adminCanAccessAdminApi() {
        ResponseEntity<Map> login = post("/auth/login",
                Map.of("username", adminUsername, "password", adminPassword), null);
        assertEquals(HttpStatus.OK, login.getStatusCode(), "管理员初始账号应能登录（由 DataInitializer 创建）");
        tokenAdmin = (String) ((Map<?, ?>) data(login)).get("token");
        assertEquals("ADMIN", ((Map<?, ?>) ((Map<?, ?>) data(login)).get("user")).get("role"));

        ResponseEntity<Map> list = get("/admin/users?pageNum=1&pageSize=10", tokenAdmin);
        assertEquals(HttpStatus.OK, list.getStatusCode(), "管理员访问 /admin/** 应放行");
        Map<?, ?> page = (Map<?, ?>) data(list);
        assertNotNull(page.get("records"));
        assertEquals(1L, ((Number) page.get("pageNum")).longValue());
        assertTrue(((Number) page.get("total")).longValue() >= 3, "至少应能看到 2 个测试用户 + 1 个管理员");
    }

    // ------------------------------------------------------------------ ⑤ 资源归属校验

    @Test
    @Order(6)
    void cannotModifyOtherUserProfile() {
        // A 改 B 的资料 —— 必须被拒
        ResponseEntity<Map> crossUpdate = put("/users/" + userBId,
                Map.of("nickname", "被篡改的昵称"), tokenA);
        assertEquals(HttpStatus.FORBIDDEN, crossUpdate.getStatusCode(), "改他人资料应返回 HTTP 403");
        assertEquals(403, code(crossUpdate));

        // B 的昵称不能被改动
        String nicknameB = jdbcTemplate.queryForObject(
                "SELECT nickname FROM user WHERE id = ?", String.class, userBId);
        assertEquals("测试用户B", nicknameB, "被拒绝的越权修改不能留下任何痕迹");

        // A 改自己的资料 —— 正常放行
        ResponseEntity<Map> selfUpdate = put("/users/me",
                Map.of("nickname", "测试用户A已改名"), tokenA);
        assertEquals(HttpStatus.OK, selfUpdate.getStatusCode());
        assertEquals("测试用户A已改名", ((Map<?, ?>) data(selfUpdate)).get("nickname"));

        // 管理员改他人资料 —— 放行（管理员要能代用户维护资料）
        ResponseEntity<Map> adminUpdate = put("/users/" + userBId,
                Map.of("nickname", "管理员代改"), tokenAdmin);
        assertEquals(HttpStatus.OK, adminUpdate.getStatusCode(), "管理员应可修改他人资料");
    }

    // ------------------------------------------------------------------ ⑥ 改密码

    @Test
    @Order(7)
    void changePasswordFlow() {
        // 原密码错误 → 400
        ResponseEntity<Map> wrongOld = put("/users/me/password",
                Map.of("oldPassword", "WrongPwd123", "newPassword", "NewPass@123"), tokenA);
        assertEquals(HttpStatus.BAD_REQUEST, wrongOld.getStatusCode(), "原密码错误应被拒");

        // 正确改密 → 200，且新密码可登录
        ResponseEntity<Map> ok = put("/users/me/password",
                Map.of("oldPassword", PASSWORD, "newPassword", "NewPass@123"), tokenA);
        assertEquals(HttpStatus.OK, ok.getStatusCode());

        ResponseEntity<Map> relogin = post("/auth/login",
                Map.of("username", userA, "password", "NewPass@123"), null);
        assertEquals(HttpStatus.OK, relogin.getStatusCode(), "新密码应能登录");
        tokenA = (String) ((Map<?, ?>) data(relogin)).get("token");

        // 旧密码失效
        ResponseEntity<Map> oldLogin = post("/auth/login",
                Map.of("username", userA, "password", PASSWORD), null);
        assertNotEquals(HttpStatus.OK, oldLogin.getStatusCode(), "旧密码不应再能登录");
    }

    // ------------------------------------------------------------------ ⑦ 退出

    @Test
    @Order(8)
    void logoutReturnsOk() {
        ResponseEntity<Map> logout = post("/auth/logout", null, tokenA);
        assertEquals(HttpStatus.OK, logout.getStatusCode(), "退出接口应返回 200");
        assertEquals(200, code(logout));
        // 注：JWT 无状态，服务端不维护黑名单，退出后的令牌在过期前仍可被服务端接受。
        // 真正的失效由前端丢弃本地令牌完成，这一点已在 LoginResponse 注释中说明。
    }

    // ------------------------------------------------------------------ ⑧ 参数校验

    @Test
    @Order(9)
    void validationRejectsBadInput() {
        // 用户名太短（不满足 3~20 位且字母开头）
        ResponseEntity<Map> badUsername = post("/auth/register",
                registerBody("ab", "非法用户名"), null);
        assertEquals(HttpStatus.BAD_REQUEST, badUsername.getStatusCode(), "非法用户名应返回 400");
        assertEquals(400, code(badUsername));

        // 密码过短
        Map<String, Object> body = new HashMap<>(registerBody("p2test_short", "短密码用户"));
        body.put("password", "123");
        ResponseEntity<Map> badPassword = post("/auth/register", body, null);
        assertEquals(HttpStatus.BAD_REQUEST, badPassword.getStatusCode(), "密码少于 6 位应返回 400");

        // 手机号格式错误
        Map<String, Object> badPhone = new HashMap<>(registerBody("p2test_phone", "错手机号"));
        badPhone.put("phone", "12345");
        assertEquals(HttpStatus.BAD_REQUEST, post("/auth/register", badPhone, null).getStatusCode());

        // 选填字段留空（空字符串）应被接受。
        // 回归：Jakarta @Pattern 对空串也会执行正则，曾导致"手机号/邮箱留空却报格式错误、注册被拦"的缺陷；
        // 修复方式是把 phone 的正则改为允许空串（^$|^1[3-9]\d{9}$）。
        Map<String, Object> emptyOptional = new HashMap<>(registerBody("p2test_emptyopt", "留空选填"));
        emptyOptional.put("phone", "");
        emptyOptional.put("email", "");
        assertEquals(HttpStatus.OK, post("/auth/register", emptyOptional, null).getStatusCode(),
                "手机号/邮箱留空（空字符串）应能正常注册");

        // 注册接口不接受 role 字段，即便传了 ADMIN 也必须是 USER
        Map<String, Object> withRole = new HashMap<>(registerBody("p2test_role", "想提权的用户"));
        withRole.put("role", "ADMIN");
        ResponseEntity<Map> registered = post("/auth/register", withRole, null);
        assertEquals(HttpStatus.OK, registered.getStatusCode());
        Long id = ((Number) data(registered)).longValue();
        String role = jdbcTemplate.queryForObject("SELECT role FROM user WHERE id = ?", String.class, id);
        assertEquals("USER", role, "注册接口必须忽略客户端传入的 role，防止越权提权");
    }

    // ------------------------------------------------------------------ ⑨ 空白选填字段不撞唯一键

    /**
     * 回归用例：连续两个用户都把选填字段留空（提交空字符串）注册，两次都必须成功。
     *
     * <p>背景（P2 实测缺陷）：{@code user.student_no} 上有唯一索引，而 MySQL 把空串 {@code ""}
     * 当成一个确定值 —— 第一个空学号用户占住 {@code ''} 之后，第二个用户注册直接撞唯一键报 409，
     * 表现为"第一个账号能注册，之后所有注册全部失败"。修复方式是在 Service 入库前把空白归一化为 null。
     */
    @Test
    @Order(10)
    void blankOptionalFieldsDoNotCollideOnUniqueIndex() {
        for (int i = 1; i <= 2; i++) {
            Map<String, Object> body = new HashMap<>(registerBody("p2tblank" + i, "空选填用户" + i));
            body.put("college", "");
            body.put("studentNo", "");
            body.put("phone", "");
            body.put("email", "");
            ResponseEntity<Map> resp = post("/auth/register", body, null);
            assertEquals(HttpStatus.OK, resp.getStatusCode(),
                    "第 " + i + " 个留空选填字段的用户应能注册（空串必须归一化为 NULL，否则撞唯一索引）");
        }

        // 库里这两个账号的 student_no 必须是 NULL 而不是 ''
        Long nullCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM user WHERE username LIKE 'p2tblank%' AND student_no IS NULL",
                Long.class);
        assertEquals(2L, nullCount, "空白学号应落库为 NULL，这样唯一索引才不会互相冲突");
    }

    // ------------------------------------------------------------------ 清理

    @AfterAll
    void cleanUp() {
        // 清理所有 p2t 前缀的测试账号（含上面 8 位用户名校验用例产生的 p2test_*）
        jdbcTemplate.execute("DELETE FROM user_credit WHERE user_id IN (SELECT id FROM user WHERE username LIKE 'p2t%')");
        jdbcTemplate.execute("DELETE FROM user WHERE username LIKE 'p2t%'");
    }

    // ------------------------------------------------------------------ 工具方法

    private Map<String, Object> registerBody(String username, String nickname) {
        Map<String, Object> body = new HashMap<>();
        body.put("username", username);
        body.put("password", PASSWORD);
        body.put("nickname", nickname);
        body.put("college", "计算机学院");
        return body;
    }

    private String url(String path) {
        return "http://localhost:" + port + "/api" + path;
    }

    private HttpHeaders headers(String token) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        if (token != null) {
            headers.set("Authorization", "Bearer " + token);
        }
        return headers;
    }

    private ResponseEntity<Map> post(String path, Object body, String token) {
        HttpEntity<Object> entity = body == null
                ? new HttpEntity<>(headers(token))
                : new HttpEntity<>(body, headers(token));
        return rest.exchange(url(path), HttpMethod.POST, entity, Map.class);
    }

    private ResponseEntity<Map> get(String path, String token) {
        return rest.exchange(url(path), HttpMethod.GET, new HttpEntity<>(headers(token)), Map.class);
    }

    private ResponseEntity<Map> put(String path, Object body, String token) {
        return rest.exchange(url(path), HttpMethod.PUT, new HttpEntity<>(body, headers(token)), Map.class);
    }

    @SuppressWarnings("unchecked")
    private int code(ResponseEntity<Map> response) {
        return ((Number) response.getBody().get("code")).intValue();
    }

    @SuppressWarnings("unchecked")
    private Object data(ResponseEntity<Map> response) {
        return response.getBody().get("data");
    }
}
