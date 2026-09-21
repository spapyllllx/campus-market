package com.campus.market.security;

import com.campus.market.common.BusinessException;
import com.campus.market.common.ResultCode;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;

/**
 * 资源归属校验工具 —— 总指令第二十五、二十六条在代码层的落点。
 *
 * <p><b>为什么必须有这么一个工具类：</b>
 * "用户A 只能改自己的商品/收藏/交易"这条规则会在 P3~P14 被反复用到。
 * 如果每个 Controller 各写一遍 {@code if (!userId.equals(currentId)) throw ...}，
 * 迟早会漏一处。集中到一个静态方法里，漏写的地方会直接编译不过（因为拿不到别的方式）。
 *
 * <p>用法（一行搞定归属校验，校验不过直接抛 403 业务异常，由全局处理器转成 Result）：
 * <pre>
 *     SecurityUtils.requireOwner(product.getUserId());   // 商品
 *     SecurityUtils.requireOwner(trade.getBuyerId());    // 交易：买家侧
 *     SecurityUtils.requireAdmin();                      // 管理员专属接口
 * </pre>
 *
 * <p>幂等约定：管理员 {@code ADMIN} 天然通过所有归属校验（他要能处理违规商品/异常交易），
 * 但"本人"永远只对真正属于自己的资源放行。
 */
public final class SecurityUtils {

    private SecurityUtils() {
    }

    /**
     * 取当前登录主体。未登录抛 401 业务异常。
     *
     * <p>注意：Controller 里更推荐直接用 {@code @RequestAttribute} 或本类的
     * {@link #getCurrentUserId()}，不要到处传 Authentication 参数。
     */
    public static LoginUser getCurrentLoginUser() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || !authentication.isAuthenticated()
                || !(authentication.getPrincipal() instanceof LoginUser loginUser)) {
            throw new BusinessException(ResultCode.UNAUTHORIZED);
        }
        return loginUser;
    }

    /** 取当前登录用户ID。这是所有资源归属判断的基准值 */
    public static Long getCurrentUserId() {
        return getCurrentLoginUser().getUserId();
    }

    /**
     * 取当前登录主体，<b>未登录返回 null 而不抛异常</b>（P5 新增）。
     *
     * <p>为什么需要它：P5 起公开商品接口允许<b>游客</b>访问
     * （{@code GET /products}、在售商品的 {@code GET /products/{id}}），
     * 但同一个方法里还要判断"访问者是不是卖家本人"（本人访问不计浏览量、
     * 且能看到自己的非公开商品）。
     *
     * <p>如果直接用 {@link #getCurrentUserId()}，游客访问会先被 401 拦掉；
     * 如果在 Controller 里用 {@code try/catch} 兜，
     * 就又把"未登录"和"认证出错"混成了一个分支。
     * 把这件事收口在这里，语义最清楚：<b>有没有身份，和有没有权限，是两件事。</b>
     */
    public static LoginUser getCurrentLoginUserOrNull() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || !authentication.isAuthenticated()
                || !(authentication.getPrincipal() instanceof LoginUser loginUser)) {
            return null;
        }
        return loginUser;
    }

    /** 取当前登录用户ID，未登录返回 null（配合 {@link #getCurrentLoginUserOrNull()} 使用） */
    public static Long getCurrentUserIdOrNull() {
        LoginUser loginUser = getCurrentLoginUserOrNull();
        return loginUser == null ? null : loginUser.getUserId();
    }

    /** 当前是否为管理员。用于"管理员看全部、普通用户看自己"这类分支 */
    public static boolean isAdmin() {
        LoginUser loginUser = getCurrentLoginUser();
        return loginUser.isAdmin();
    }

    /** 管理员校验：不通过抛 403 */
    public static void requireAdmin() {
        if (!isAdmin()) {
            throw new BusinessException(ResultCode.FORBIDDEN, "需要管理员权限");
        }
    }

    /**
     * 资源归属校验：当前用户必须是该资源的所有者（或管理员）。
     *
     * @param ownerId 资源所有者ID（商品卖家 / 收藏人 / 交易买卖任一方 / 评价人）
     */
    public static void requireOwner(Long ownerId) {
        LoginUser loginUser = getCurrentLoginUser();
        if (loginUser.isAdmin()) {
            return;
        }
        if (ownerId == null || !ownerId.equals(loginUser.getUserId())) {
            throw new BusinessException(ResultCode.FORBIDDEN, "只能操作自己的数据");
        }
    }

    /**
     * "本人或管理员"校验 —— 用于 {@code /users/{id}} 这类既允许本人改、
     * 又允许管理员代改的接口。它也顺带覆盖了 requireOwner 覆盖不到的场景
     * （例如管理员修改他人资料不属于"拥有"该资源）。
     */
    public static void requireSelfOrAdmin(Long userId) {
        LoginUser loginUser = getCurrentLoginUser();
        if (loginUser.isAdmin()) {
            return;
        }
        if (userId == null || !userId.equals(loginUser.getUserId())) {
            throw new BusinessException(ResultCode.FORBIDDEN, "只能查看或修改自己的资料");
        }
    }

    /**
     * 严格"仅本人"校验 —— 哪怕管理员也不放行。
     *
     * <p>用于修改密码这类操作：管理员可以禁用账号、重置资料，
     * 但不应该能"以该用户身份"改密码（那等于可以冒充登录）。
     * 当前项目里 {@code PUT /users/me/password} 走的就是这条。
     */
    public static void requireSelf(Long userId) {
        LoginUser loginUser = getCurrentLoginUser();
        if (userId == null || !userId.equals(loginUser.getUserId())) {
            throw new BusinessException(ResultCode.FORBIDDEN, "只能操作自己的数据");
        }
    }
}
