package com.campus.market.service;

import com.campus.market.dto.AuditRecordVO;
import com.campus.market.dto.AuditResultVO;

import java.util.List;

/**
 * <b>商品审核编排服务</b> —— P7 新增，架构里的"编排层"（{@code docs/开发总计划.md} §七）。
 *
 * <pre>
 * ProductService → <b>ProductAuditService</b> → AgentAuditService → 结构化结果 → 审核决策 → 商品状态更新
 * </pre>
 *
 * <p>本接口负责两件<b>别人不该管</b>的事：
 * <ol>
 *   <li><b>状态流转</b>：把 {@code AgentAuditService} 的结论映射成 {@code product.status}
 *       （PASS→APPROVED→ON_SALE 同事务 / REJECT→REJECTED / MANUAL_REVIEW→MANUAL_REVIEW），
 *       并写 {@code audit_time} / {@code publish_time} / {@code reject_reason}；</li>
 *   <li><b>留痕</b>：往 {@code product_audit} 落一行（一次审核一行）。</li>
 * </ol>
 *
 * <p><b>为什么状态流转必须收口在这里</b>（总指令第二十八条、第四十三条 + P7 执行纪律第 5 条）：
 * 审核链路是"唯一能把商品置成 ON_SALE 的自动化入口"。
 * 一旦这层逻辑散落到 Controller 或审核器里，就会出现第二条入口，
 * 而"审核未通过的商品不能进公开市场"这条底线就再也说不清了。
 *
 * <p><b>异常降级</b>（总指令第十三条、接口契约 §5.3）：审核器抛异常时本服务
 * <b>禁止默认通过</b>，必须把商品转入 {@code MANUAL_REVIEW} 并留痕 —— 见实现类。
 */
public interface ProductAuditService {

    /**
     * 对一件商品执行一次<b>同步审核</b>并落状态与留痕（同一事务）。
     *
     * <p>调用约定：调用方（{@code ProductServiceImpl}）必须先把商品置为
     * {@link com.campus.market.enums.ProductStatus#PENDING_REVIEW} 再调用本方法。
     * 若商品当前状态不是 {@code PENDING_REVIEW}，本方法<b>什么都不做并返回 null</b> ——
     * 宁可"审核没跑"，也不能让一条意外的调用把在售商品的状态改写掉。
     *
     * @param productId 商品 id（已逻辑删除 → 410）
     * @return 结构化审核结果；商品不在待审核状态时返回 {@code null}
     */
    AuditResultVO audit(Long productId);

    /**
     * 查询某商品的审核记录（{@code audit_time} 倒序，{@code id} 倒序兜底）。
     *
     * <p>仅商品所有者可见（管理员 P9 再放宽）—— 归属校验在本方法内完成。
     *
     * @param productId 商品 id（不存在 / 已逻辑删除 → 410；非本人 → 403）
     */
    List<AuditRecordVO> listByProduct(Long productId);
}
