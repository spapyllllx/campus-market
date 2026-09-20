package com.campus.market.controller;

import com.campus.market.common.PageQuery;
import com.campus.market.common.PageResult;
import com.campus.market.common.Result;
import com.campus.market.dto.UserVO;
import com.campus.market.security.SecurityUtils;
import com.campus.market.service.UserService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 管理员 - 用户管理（P2 最小探针）。
 *
 * <p>本阶段只提供"用户列表 + 单个用户详情"两个只读接口，用途有三：
 * <ol>
 *   <li>让 {@code /api/admin/**} 这个前缀真实存在，从而能验证
 *       "普通用户访问管理员接口返回 403"（P2 测试要求）；</li>
 *   <li>给 P9 管理员后台留出挂载点，届时在此扩展禁用/启用等写操作；</li>
 *   <li>演示"路径级角色拦截 + 方法级校验"两层防护。</li>
 * </ol>
 *
 * <p>注意 {@code SecurityUtils.requireAdmin()} 不是重复劳动：
 * 过滤链里的 {@code /admin/** → hasRole(ADMIN)} 是路径级规则，
 * 一旦有人误改了 SecurityConfig 的匹配规则，这一行就是最后一道保险。
 */
@RestController
@RequestMapping("/admin/users")
@RequiredArgsConstructor
public class AdminUserController {

    private final UserService userService;

    /** 用户列表（分页） */
    @GetMapping
    public Result<PageResult<UserVO>> listUsers(PageQuery query) {
        SecurityUtils.requireAdmin();
        return Result.ok(userService.listUsers(query));
    }

    /** 指定用户的完整资料（含手机号/学号，管理员可见） */
    @GetMapping("/{id}")
    public Result<UserVO> getUser(@PathVariable Long id) {
        SecurityUtils.requireAdmin();
        return Result.ok(userService.getUserProfile(id));
    }
}
