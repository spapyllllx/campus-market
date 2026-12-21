package com.campus.market.controller;

import com.campus.market.common.PageResult;
import com.campus.market.common.Result;
import com.campus.market.dto.AdminBreachVO;
import com.campus.market.dto.AdminTradeQuery;
import com.campus.market.dto.AdminTradeVO;
import com.campus.market.dto.MessageVO;
import com.campus.market.dto.TradeEvidenceVO;
import com.campus.market.security.SecurityUtils;
import com.campus.market.service.TradeService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 管理员 - 交易违约处理（2026-11-18 违约与售后处理 L1）。
 *
 * <p>违约链路的最终裁决点：用户侧取消交易时可携带 {@code breachParty} 申报违约
 * （POST /trades/{id}/cancel），但申报只是记录；**扣信誉分必须由管理员在这里确认** ——
 * AI 不参与违约判定，普通用户无权触碰（{@code /admin/**} 路径级 hasRole(ADMIN) + 方法内
 * {@code requireAdmin()} 双保险，与 {@code AdminUserController} 同套路）。
 *
 * <p>接口清单：
 * <pre>
 *   GET  /admin/transactions                全部交易（可按 status / cancelType / breachConfirmed 筛）
 *   POST /admin/transactions/{id}/breach    确认违约：对违约方扣信誉分（配置 campus.credit.breach-deduction，默认 5）
 *   POST /admin/transactions/{id}/breach/reject  驳回违约申报（误报出队，2026-11-19 新增）
 *   GET  /admin/transactions/{id}/evidence  违约证据列表（用户补充的文字+截图，2026-11-20 新增）
 *   GET  /admin/transactions/{id}/messages  双方会话沟通记录（只读，2026-11-20 新增）
 * </pre>
 * 扣分记录可查：GET /admin/credit-logs（{@link AdminCreditController}）。
 */
@RestController
@RequestMapping("/admin/transactions")
@RequiredArgsConstructor
public class AdminTradeController {

    private final TradeService tradeService;

    /**
     * 管理员交易列表（仅管理员）—— 违约工作台的数据源。
     * <pre>GET /api/admin/transactions?cancelType=BREACH&amp;breachConfirmed=false&amp;pageNum=1&amp;pageSize=10</pre>
     * {@code cancelType=BREACH} + {@code breachConfirmed=false} 即"待处理违约申报队列"；
     * {@code breachConfirmed=true} 为已确认（已扣分）的历史。
     */
    @GetMapping
    public Result<PageResult<AdminTradeVO>> list(AdminTradeQuery query) {
        SecurityUtils.requireAdmin();
        return Result.ok(tradeService.adminList(query));
    }

    /**
     * 确认交易违约（仅管理员）。
     * <pre>POST /api/admin/transactions/{id}/breach</pre>
     * 前提（2026-11-19 放宽）：① 已取消（CANCELLED）且 cancel_type=BREACH（取消时申报违约）；
     * ② 已完成（COMPLETED）且 breach_by 非空（售后申报 §8.10.10）。
     * 成功 → 违约方信誉分扣减并重算、credit_log 落一条 TRANSACTION_BREACH 记录；
     * 重复确认 → 409（同一交易违约只判定一次）。
     */
    @PostMapping("/{id}/breach")
    public Result<AdminBreachVO> confirmBreach(@PathVariable Long id) {
        SecurityUtils.requireAdmin();
        return Result.ok("违约已确认，已对违约方扣减信誉分", tradeService.confirmBreach(id));
    }

    /**
     * 驳回违约申报（仅管理员，2026-11-19 新增）—— 误报出队。
     * <pre>POST /api/admin/transactions/{id}/breach/reject</pre>
     * 判定申报不成立：清空 breach_by/breach_reason，取消违约（BREACH）同时置回 MUTUAL。
     * 已确认扣分的不可驳回（409）；驳回后当事人可重新申报。
     */
    @PostMapping("/{id}/breach/reject")
    public Result<Void> rejectBreach(@PathVariable Long id) {
        SecurityUtils.requireAdmin();
        tradeService.rejectBreachDeclaration(id);
        return Result.ok("已驳回该违约申报", null);
    }

    // ------------------------------------------------------------------ 证据与沟通记录（2026-11-20）

    /**
     * 违约证据列表（仅管理员，2026-11-20 新增）—— 用户补充的文字说明 + 截图。
     * <pre>GET /api/admin/transactions/{id}/evidence</pre>
     * 按提交时间正序；每条带提交人昵称与其在交易中的角色（买家/卖家）。
     * 交易不存在 410。
     */
    @GetMapping("/{id}/evidence")
    public Result<java.util.List<TradeEvidenceVO>> listEvidence(@PathVariable Long id) {
        SecurityUtils.requireAdmin();
        return Result.ok(tradeService.listEvidenceAsAdmin(id));
    }

    /**
     * 双方会话沟通记录（仅管理员，2026-11-20 新增，只读）—— 交易由会话发起，
     * 管理员判定违约时最需要的就是"双方之前到底怎么说的"。
     * <pre>GET /api/admin/transactions/{id}/messages</pre>
     * 按时间正序、最多 200 条；<b>只读</b>：不标已读、不提供管理员往会话发消息的入口
     * （管理员不是交易参与方，插话会破坏"双方沟通"的数据边界）。
     * 交易不存在 410；未经会话发起（历史数据兜底）返回空列表。
     */
    @GetMapping("/{id}/messages")
    public Result<java.util.List<MessageVO>> listMessages(@PathVariable Long id) {
        SecurityUtils.requireAdmin();
        return Result.ok(tradeService.adminListMessages(id));
    }
}
