package com.campus.market.service;

/**
 * 评价内容审核器 —— 2026-11-18 迭代八（spapy 指令：评价板块也要自动审核，过滤不良发言）。
 *
 * <p>与商品发布审核（{@code ProductAuditService → AgentAuditService}）同一套思路：
 * 发布内容先过一遍<b>同步自动审核</b>，违规内容不落库、直接给用户可读的拒绝原因。
 *
 * <p><b>为什么评价不走商品审核那套三分支（PASS/REJECT/MANUAL_REVIEW）</b>：
 * 商品审核转人工靠的是 {@code product_audit} 表 + 管理员人工复核队列（P9），
 * 而评价没有对应的复核队列与状态字段——转人工等于没有出口。
 * 因此评价侧口径更严：<b>命中即拒（400）</b>，不命中即通过，判定结果只有两种。
 *
 * <p>审核器是纯内存规则（确定性、零外部调用），与 {@code RuleEngineAuditService}
 * 互为对照；将来接真实 AI 时按 P8 的模式扩展 provider 选择，编排入口不变。
 */
public interface ReviewAuditService {

    /**
     * 审核器版本号（写日志用，便于回溯"哪一版词表放行/拒绝了什么"）。
     */
    String agentVersion();

    /**
     * 审核评价文本。<b>违规即抛 {@code BusinessException}（400）</b>，
     * 异常 message 为面向用户的中文拒绝原因（含命中的违规类别，不含词表原文以外的内部细节）；
     * 合规内容静默返回。{@code null} / 空白文本视为合规（评价正文本身是选填的）。
     */
    void check(String content);
}
