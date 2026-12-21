package com.campus.market.dto;

import lombok.Data;

/**
 * 取消交易入参 —— P11（接口契约 §8.10.2）。
 *
 * <p>取消原因可选（≤255 字）。请求体可以整个省略：{@code POST /trades/{id}/cancel} 不带 body 也能取消。
 *
 * <p><b>违约申报（2026-11-18 L1 新增）</b>：{@code breachParty} 可选，取值 {@code BUYER / SELLER}。
 * 携带时本次取消被标记为「违约取消」（{@code cancel_type=BREACH}）并记录违约方；
 * 仅 {@code TRADING}（存量 {@code ACCEPTED}）状态可申报 —— {@code PENDING}（卖家尚未确认）
 * 的取消不构成违约，携带即 409。**申报不扣分**：扣分由管理员确认违约后统一触发。
 */
@Data
public class TradeCancelRequest {

    /** 取消原因（可选，≤255 字）；申报违约时同时记入 trade.breach_reason */
    private String reason;

    /**
     * 违约方申报（可选）：BUYER / SELLER（不区分大小写）。
     * 不带 = 普通协商取消（MUTUAL）；带 = 违约取消申报（BREACH），是否扣分由管理员最终确认。
     */
    private String breachParty;
}
