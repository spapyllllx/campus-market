package com.campus.market.controller;

import com.campus.market.common.PageResult;
import com.campus.market.common.Result;
import com.campus.market.dto.AdminAuditHistoryVO;
import com.campus.market.dto.AdminAuditItemVO;
import com.campus.market.dto.AdminAuditQuery;
import com.campus.market.dto.AdminReviewRequest;
import com.campus.market.dto.AdminReviewResultVO;
import com.campus.market.dto.AgentAuditLogVO;
import com.campus.market.security.SecurityUtils;
import com.campus.market.service.AdminAuditService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 管理员 - 商品审核工作台与人工复核 —— P9（接口契约 §8.8）。
 *
 * <p>五个接口：待复核队列、审核历史、Agent 调用日志（三个只读）+ 人工通过 / 人工拒绝（两个动作）。
 *
 * <p><b>两层权限防护</b>（AUTH-03，与 {@link AdminUserController} / {@link AdminCategoryController}
 * 完全同一模式）：路径级 {@code /admin/** → hasRole(ADMIN)} + 方法级
 * {@link SecurityUtils#requireAdmin()}。后者不是重复劳动 ——
 * 一旦有人误改 {@code SecurityConfig} 的匹配规则，这一行就是最后一道保险。
 *
 * <p><b>Controller 里没有任何审核判定与状态流转</b>（总指令第二十九条、P9 执行纪律第 4 条）：
 * 它只做三件事 —— 绑定查询参数、把结果套进统一返回结构、把"已由服务层定好的结果"
 * 翻成一句提示文案。人工通过 / 拒绝真正改状态的地方是全系统唯一的状态流转收口
 * {@code ProductAuditService#manualReview}，本类只是转发的转发。
 *
 * <p>关于路径形态：{@code /admin/audits/pending}、{@code /admin/audits/history} 都是单段，
 * 而 {@code /admin/audits/{productId}/logs} 是两段，两者<b>不会互相遮蔽</b>；
 * 本控制器也没有 {@code /{productId}} 这种单段路径变量的 GET 映射，
 * 因此不存在 P5 那种"路径变量吃掉字面量路径"的顺序陷阱。
 */
@RestController
@RequestMapping("/admin/audits")
@RequiredArgsConstructor
public class AdminAuditController {

    private final AdminAuditService adminAuditService;

    /**
     * 待复核队列：卡在 {@code MANUAL_REVIEW} 的商品（分页，按进入复核时间倒序）。
     *
     * <pre>
     *   GET /api/admin/audits/pending?pageNum=1&amp;pageSize=10&amp;keyword=键盘
     * </pre>
     */
    @GetMapping("/pending")
    public Result<PageResult<AdminAuditItemVO>> pending(AdminAuditQuery query) {
        SecurityUtils.requireAdmin();
        return Result.ok(adminAuditService.listPending(query));
    }

    /**
     * 审核历史：{@code product_audit} 全量（AI 行 + 人工行），可按结论 / 来源 / 是否人工复核 / 名称快照筛选。
     *
     * <pre>
     *   GET /api/admin/audits/history?pageNum=1&amp;pageSize=10&amp;auditSource=MANUAL&amp;manualReviewed=1
     * </pre>
     */
    @GetMapping("/history")
    public Result<PageResult<AdminAuditHistoryVO>> history(AdminAuditQuery query) {
        SecurityUtils.requireAdmin();
        return Result.ok(adminAuditService.listHistory(query));
    }

    /**
     * 某商品历次 Agent 审核日志（含 {@code raw_output} 原始输出与 {@code ERROR} 记录）—— 只读。
     *
     * <p>复核对话框的"AI 到底输出了什么"就靠它：{@code raw_output} 原样返回、不截断，
     * 由前端在展示端折叠（P9 参数 F）。
     */
    @GetMapping("/{productId}/logs")
    public Result<List<AgentAuditLogVO>> logs(@PathVariable Long productId) {
        SecurityUtils.requireAdmin();
        return Result.ok(adminAuditService.listAgentLogs(productId));
    }

    /**
     * 人工复核<b>通过</b>：{@code MANUAL_REVIEW → APPROVED →（同事务）ON_SALE}，商品进公开市场。
     *
     * <p>{@code request} 允许为空（通过时的复核意见可选）—— 前端可以完全不带 body 提交。
     */
    @PostMapping("/{productId}/approve")
    public Result<AdminReviewResultVO> approve(@PathVariable Long productId,
                                              @RequestBody(required = false) AdminReviewRequest request) {
        SecurityUtils.requireAdmin();
        AdminReviewResultVO result = adminAuditService.approve(productId, commentOf(request));
        return Result.ok("已人工复核通过，商品已上架到公开市场", result);
    }

    /**
     * 人工复核<b>拒绝</b>：商品转 {@code REJECTED} 且不公开，
     * {@code reject_reason} = 管理员填写的复核意见原文（卖家在「我的商品」里可见）。
     *
     * <p>{@code comment} 为空白时由服务层抛 400（不在这里判空：校验口径只有一处）。
     */
    @PostMapping("/{productId}/reject")
    public Result<AdminReviewResultVO> reject(@PathVariable Long productId,
                                             @RequestBody(required = false) AdminReviewRequest request) {
        SecurityUtils.requireAdmin();
        AdminReviewResultVO result = adminAuditService.reject(productId, commentOf(request));
        return Result.ok("已人工复核拒绝，商品未通过审核", result);
    }

    private String commentOf(AdminReviewRequest request) {
        return request == null ? null : request.getComment();
    }
}
