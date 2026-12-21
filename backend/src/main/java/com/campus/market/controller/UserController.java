package com.campus.market.controller;

import com.campus.market.common.Result;
import com.campus.market.dto.CreditLogVO;
import com.campus.market.dto.CreditVO;
import com.campus.market.dto.PasswordUpdateRequest;
import com.campus.market.dto.UserProfileUpdateRequest;
import com.campus.market.dto.UserPublicVO;
import com.campus.market.dto.UserVO;
import com.campus.market.security.SecurityUtils;
import com.campus.market.service.CreditService;
import com.campus.market.service.UserService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 用户资料接口。
 *
 * <p>权限设计（总指令第二十五条：权限必须由后端校验，不能靠前端隐藏按钮）：
 * <ul>
 *   <li>{@code /users/me} —— 只认令牌里的用户ID，前端传什么都不作数；</li>
 *   <li>{@code PUT /users/{id}} —— 走 {@link SecurityUtils#requireSelfOrAdmin}，
 *       本人或管理员可改，改他人资料返回 403（这是"改他人资料被拒"的验证点）；</li>
 *   <li>{@code GET /users/{id}} —— 公开资料（脱敏），登录即可看，供商品详情页展示卖家。</li>
 * </ul>
 */
@RestController
@RequestMapping("/users")
@RequiredArgsConstructor
public class UserController {

    private final UserService userService;
    private final CreditService creditService;

    /** 本人的完整资料（含手机号、学号等私密字段） */
    @GetMapping("/me")
    public Result<UserVO> me() {
        return Result.ok(userService.getUserProfile(SecurityUtils.getCurrentUserId()));
    }

    /** 修改本人资料 */
    @PutMapping("/me")
    public Result<UserVO> updateMe(@Valid @RequestBody UserProfileUpdateRequest request) {
        return Result.ok("资料已更新", userService.updateCurrentUserProfile(request));
    }

    /**
     * 修改本人密码。
     *
     * <p>用 {@code requireSelf} 而非 {@code requireOwner}：管理员也不该能改他人密码
     * （那等于可以冒充登录），所以这里刻意不放行管理员。
     */
    @PutMapping("/me/password")
    public Result<Void> updatePassword(@Valid @RequestBody PasswordUpdateRequest request) {
        Long currentUserId = SecurityUtils.getCurrentUserId();
        SecurityUtils.requireSelf(currentUserId);
        userService.updatePassword(currentUserId, request);
        return Result.ok("密码已修改", null);
    }

    /** 他人公开资料（脱敏，不含手机号/邮箱/学号） */
    @GetMapping("/{id}")
    public Result<UserPublicVO> publicProfile(@PathVariable Long id) {
        return Result.ok(userService.getPublicProfile(id));
    }

    /**
     * 用户信誉明细（P14，接口契约 §8.12）—— 只读投影，登录即可看。
     *
     * <p><b>刻意不提供 {@code /users/me/credit}</b>：它与 {@code /users/{id}/credit} 同形态（都是两段），
     * 一旦并存就要依赖"字面量优先于路径变量"的匹配顺序，而本项目已经踩过
     * {@code /products/{id}} 吃掉 {@code /products/my} 的坑（见 {@code SecurityConfig#PRIVATE_GET} 注释）。
     * 本人明细同样走本接口，由前端传 {@code /users/me} 返回的 id —— 一条路径、零歧义。
     */
    @GetMapping("/{id}/credit")
    public Result<CreditVO> credit(@PathVariable Long id) {
        return Result.ok(creditService.getCreditDetail(id));
    }

    /**
     * 信誉分加分 / 扣分明细（2026-11-19，spapy 要求新增）—— **仅本人或管理员**。
     *
     * <p>与 {@link #credit} 的可见性差异：信誉统计（平均分/好评率）是公开信息，
     * 但聚合到一起的调分台账（哪条评价扣了几分、哪笔交易违约扣了几分）不给旁人翻。
     * 路径形态与 {@code /{id}/credit} 同风格（三段），无字面量 / 变量遮蔽问题。
     */
    @GetMapping("/{id}/credit-logs")
    public Result<List<CreditLogVO>> creditLogs(@PathVariable Long id) {
        SecurityUtils.requireSelfOrAdmin(id);
        return Result.ok(creditService.getCreditChangeLogs(id));
    }

    /**
     * 修改指定用户资料 —— 归属校验落点。
     *
     * <p>P2 提供它是为了让"资源归属校验"能被端到端验证；
     * P9 管理员后台的用户管理会正式使用这个入口。
     */
    @PutMapping("/{id}")
    public Result<UserVO> updateUser(@PathVariable Long id,
                                     @Valid @RequestBody UserProfileUpdateRequest request) {
        SecurityUtils.requireSelfOrAdmin(id);
        return Result.ok("资料已更新", userService.updateProfile(id, request));
    }
}
