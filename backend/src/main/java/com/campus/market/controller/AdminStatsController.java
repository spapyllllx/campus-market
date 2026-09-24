package com.campus.market.controller;

import com.campus.market.common.Result;
import com.campus.market.dto.AdminStatsVO;
import com.campus.market.security.SecurityUtils;
import com.campus.market.service.AdminStatsService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 管理员 - 数据统计 —— P15（接口契约 §8.13）。
 *
 * <p>唯一接口 {@code GET /admin/stats/overview}：一次返回全部统计卡片数据。
 * 无请求参数、无写入入口（P15 只读聚合，不做导出 / 明细下钻 / 时间序列）。
 *
 * <p><b>两层权限防护</b>（AUTH-03，与 {@link AdminAuditController} / {@link AdminUserController}
 * 完全同一模式）：路径级 {@code /admin/** → hasRole(ADMIN)} + 方法级
 * {@link SecurityUtils#requireAdmin()}。后者是误改 {@code SecurityConfig} 时的最后一道保险。
 *
 * <p><b>Controller 零业务判断</b>（总指令第二十八条）：所有统计口径都收口在
 * {@code AdminStatsServiceImpl}，本类只做"转发 + 套统一返回结构"。
 */
@RestController
@RequestMapping("/admin/stats")
@RequiredArgsConstructor
public class AdminStatsController {

    private final AdminStatsService adminStatsService;

    /**
     * 平台数据总览。
     *
     * <pre>
     *   GET /api/admin/stats/overview
     * </pre>
     */
    @GetMapping("/overview")
    public Result<AdminStatsVO> overview() {
        SecurityUtils.requireAdmin();
        return Result.ok(adminStatsService.getOverview());
    }
}
