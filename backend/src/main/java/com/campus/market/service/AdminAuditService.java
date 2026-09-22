package com.campus.market.service;

import com.campus.market.common.PageResult;
import com.campus.market.dto.AdminAuditHistoryVO;
import com.campus.market.dto.AdminAuditItemVO;
import com.campus.market.dto.AdminAuditQuery;
import com.campus.market.dto.AdminReviewResultVO;
import com.campus.market.dto.AgentAuditLogVO;

import java.util.List;

/**
 * <b>管理员审核工作台服务</b> —— P9 新增（接口契约 §8.8）。
 *
 * <p>职责边界（这是本阶段最容易越界的地方，写清楚）：
 * <ul>
 *   <li><b>本接口只做查询 + 转发</b>：待复核队列、审核历史、Agent 调用日志三个只读查询，
 *       加上把人工复核动作<b>转发给编排层</b> {@code ProductAuditService#manualReview}；</li>
 *   <li><b>不做状态流转</b>：人工通过 / 拒绝改 {@code product.status}，
 *       那是编排层（{@code ProductAuditService}）的既有职责 ——
 *       本类若自己写一套 if，就等于给系统加了"第二个能把商品置成 ON_SALE 的入口"
 *       （总指令第二十八条、第四十三条 + P9 执行纪律第 4 条）；</li>
 *   <li><b>不写 {@code agent_audit_log}</b>：该表只由审核编排层写入（§8.7.10），
 *       本阶段对它<b>只读</b>（P9 执行纪律第 5 条 / AUTH-04 的边界不变）。</li>
 * </ul>
 *
 * <p>权限：所有方法都要求管理员（路由侧 {@code /admin/** → hasRole(ADMIN)} + 方法级
 * {@code requireAdmin()} 双层，AUTH-03）。非管理员一律 403、未登录 401。
 */
public interface AdminAuditService {

    /**
     * 待复核列表：卡在 {@code MANUAL_REVIEW} 的商品，按<b>进入复核时间</b>倒序分页。
     *
     * @param query 分页 + 关键词（按商品标题模糊匹配）
     */
    PageResult<AdminAuditItemVO> listPending(AdminAuditQuery query);

    /**
     * 审核历史：{@code product_audit} 全量（AI 行与人工行都在），
     * 可按结论 / 来源 / 是否人工复核 / 商品名称快照筛选。
     */
    PageResult<AdminAuditHistoryVO> listHistory(AdminAuditQuery query);

    /**
     * 某商品历次 Agent 审核日志（含 {@code raw_output} 原始输出与 {@code ERROR} 记录）——<b>只读</b>。
     *
     * @param productId 商品 id（不存在 / 已逻辑删除 → 410）
     */
    List<AgentAuditLogVO> listAgentLogs(Long productId);

    /**
     * 人工复核<b>通过</b>：商品转在售并进公开市场，落一行 {@code audit_source=MANUAL} 的审核记录。
     *
     * @param comment 复核意见（可选）
     */
    AdminReviewResultVO approve(Long productId, String comment);

    /**
     * 人工复核<b>拒绝</b>：商品不公开，{@code reject_reason} = 复核意见原文（卖家可见）。
     *
     * @param comment 拒绝原因（<b>必填</b>，空白 → 400）
     */
    AdminReviewResultVO reject(Long productId, String comment);
}
