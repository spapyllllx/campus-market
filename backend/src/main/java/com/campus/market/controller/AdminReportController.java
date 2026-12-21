package com.campus.market.controller;

import com.campus.market.common.PageResult;
import com.campus.market.common.Result;
import com.campus.market.dto.AdminReportQuery;
import com.campus.market.dto.ReportHandleRequest;
import com.campus.market.dto.ReportVO;
import com.campus.market.security.SecurityUtils;
import com.campus.market.service.ReportService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 管理员 - 举报处理（举报功能，2026-11-18，接口契约 §8.15）。
 *
 * <p>与 {@link AdminTradeController} 同套路：{@code /admin/**} 路径级 hasRole(ADMIN)
 * + 方法内 {@code requireAdmin()} 双保险。
 *
 * <p>处置语义：通过（ACCEPT）→ 举报成立、商品下架；驳回（REJECT）→ 商品不动。
 * 已处理的举报不可再次处理（409）—— 处理结果要能作为事后追溯依据。
 */
@RestController
@RequestMapping("/admin/reports")
@RequiredArgsConstructor
public class AdminReportController {

    private final ReportService reportService;

    /**
     * 举报列表（仅管理员，分页，创建时间倒序）。
     * <pre>GET /api/admin/reports?status=PENDING&amp;reasonType=FAKE_INFO&amp;pageNum=1&amp;pageSize=10</pre>
     * {@code status=PENDING} 即"待处理举报队列"。
     */
    @GetMapping
    public Result<PageResult<ReportVO>> list(AdminReportQuery query) {
        SecurityUtils.requireAdmin();
        return Result.ok(reportService.adminList(query));
    }

    /**
     * 处理举报（仅管理员）。
     * <pre>POST /api/admin/reports/{id}/handle  body: {"action": "ACCEPT", "note": "图文严重不符"}</pre>
     * ACCEPT → 记录置「举报成立」并把商品下架；REJECT → 记录置「举报不成立」，商品不变。
     * 非 PENDING 的记录重复处理 → 409。
     */
    @PostMapping("/{id}/handle")
    public Result<ReportVO> handle(@PathVariable Long id, @RequestBody ReportHandleRequest request) {
        SecurityUtils.requireAdmin();
        ReportVO vo = reportService.handle(id, request);
        return Result.ok("ACCEPT".equalsIgnoreCase(request == null ? null : request.getAction())
                ? "举报已受理，商品已下架"
                : "举报已驳回，商品保持原状", vo);
    }
}
