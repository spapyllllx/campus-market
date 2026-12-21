package com.campus.market.dto;

import lombok.Data;

/**
 * 售后违约申报入参 —— 接口契约 §8.10.10（2026-11-19 新增）。
 *
 * <p><b>适用场景</b>：交易已完成（{@code COMPLETED}，即买家已支付并确认收货）之后，
 * 任一方发现"货不对板 / 虚假发货 / 到手刀 / 收货后失联"等违约情形，向平台申报售后违约。
 * 申报只是记录（写 {@code trade.breach_by / breach_reason}），<b>不改变交易状态、不动商品、不扣分</b> ——
 * 扣分由管理员确认（{@code POST /admin/transactions/{id}/breach}）统一触发，与取消违约链路同一出口。
 *
 * <p>与「取消时申报违约」（§8.10.9）的分工：取消违约发生在交易<strong>进行中</strong>，
 * 售后申报发生在交易<strong>完成后</strong>；两者落同一组字段、共用同一管理员确认入口。
 */
@Data
public class TradeAfterSaleRequest {

    /**
     * 违约方（必填）：BUYER / SELLER（不区分大小写）。
     * 申报方既可以指控对方，也可以主动承认己方违约（管理员判定时是重要参考）。
     */
    private String breachParty;

    /** 情况说明（必填，≤255 字）：会展示给管理员作为判定依据，售后场景强制必填 */
    private String reason;
}
