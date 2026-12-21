package com.campus.market.dto;

import jakarta.validation.constraints.NotBlank;
import lombok.Data;

import java.util.Set;

/**
 * 模拟支付请求 —— 2026-11-18 迭代十。
 *
 * <p>只接受 {@code payMethod} 一个字段：金额 = 交易价格快照（后端推导，不接受前端传值）；
 * 支付单号 / 支付时间由后端生成。模拟支付没有真实资金流，但入参校验与防重放口径
 * 与真实支付保持同构（非法渠道 → 400；重复支付 → 409）。
 */
@Data
public class TradePayRequest {

    /** 合法的模拟支付渠道 */
    public static final Set<String> LEGAL_METHODS = Set.of("WECHAT", "ALIPAY", "CAMPUS_CARD");

    /** 支付方式：WECHAT 微信支付 / ALIPAY 支付宝 / CAMPUS_CARD 校园卡 */
    @NotBlank(message = "支付方式不能为空")
    private String payMethod;
}
