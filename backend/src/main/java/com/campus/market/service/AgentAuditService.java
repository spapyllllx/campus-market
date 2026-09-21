package com.campus.market.service;

import com.campus.market.dto.AuditInput;
import com.campus.market.dto.AuditResultVO;

/**
 * <b>商品审核器</b> —— 审核能力的唯一出口（P7 新增）。
 *
 * <p>架构落点（{@code docs/开发总计划.md} §七）：
 * <pre>
 * ProductService → ProductAuditService → <b>AgentAuditService</b> → 结构化结果 → 审核决策 → 商品状态更新
 * </pre>
 *
 * <p><b>本接口的设计意图是"可替换"</b>：
 * <ul>
 *   <li>P7 的实现是 {@code RuleEngineAuditService}（纯代码规则引擎 {@code rule-engine-v1}）——
 *       零外部调用、零成本、可离线跑、确定性输出；</li>
 *   <li>P8 会实现同一个接口的 AI 版并替换/并行，<b>本接口签名与
 *       {@link AuditResultVO} 的字段都不变</b>；</li>
 *   <li>状态流转不在这里 —— 本接口只负责"打分并给出结论"，
 *       "结论怎么落到 product.status" 由 {@link ProductAuditService} 统一负责。
 *       这样 P8 换实现时，状态机逻辑一行都不用改。</li>
 * </ul>
 *
 * <p><b>权限边界（AUTH-04）</b>：审核器是后端内部服务 ——
 * <b>没有账号、没有 HTTP 入口、不需要 token</b>，只能被 {@link ProductAuditService} 调用。
 * 它读的是 {@link AuditInput}（一个不含卖家 id、不含状态字段的快照），
 * 因此代码上就触达不到用户 / 信誉 / 交易 / 评价的数据。这正是 AUTH-04 的满足方式。
 *
 * <p><b>异常语义</b>：实现类可以抛运行时异常（P8 的真实 AI 会超时/报错）。
 * 调用方（{@code ProductAuditService}）**必须**把异常转成"转人工复核"，
 * <b>绝不允许默认通过</b>（总指令第十三条、接口契约 §5.3）。
 */
public interface AgentAuditService {

    /**
     * 审核一件商品。
     *
     * @param input 商品内容快照（名称 / 描述 / 分类 / 价格 / 图片有无）
     * @return 结构化审核结果（{@code result / riskScore / riskLevel / riskTypes / reasons / suggestion / agentVersion}）
     * @throws RuntimeException 审核器自身故障（调用方须转人工复核，不得默认通过）
     */
    AuditResultVO audit(AuditInput input);

    /**
     * 审核器版本号，如 {@code rule-engine-v1}。
     *
     * <p>单列一个方法而不是让调用方写常量：P8 换成 AI 实现后，
     * 审核记录查询接口回填的版本号要自动跟着变，不该在别处再改一遍。
     */
    String agentVersion();
}
