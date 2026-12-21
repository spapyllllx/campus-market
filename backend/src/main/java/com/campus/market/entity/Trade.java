package com.campus.market.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import com.campus.market.enums.BreachParty;
import com.campus.market.enums.TradeCancelType;
import com.campus.market.enums.TradePayStatus;
import com.campus.market.enums.TradeStatus;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 交易实体 —— 表 trade。
 *
 * <p>表名说明：业务上叫「交易」，但 TRANSACTION 属 SQL 保留字族，
 * 代码生成器与部分 ORM 会踩坑，故表名定为 trade（契约文档已登记该决策）。
 *
 * <p>price 是下单时商品价格的快照：商品后续改价不影响已产生的交易。
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("trade")
public class Trade extends BaseEntity {

    /** 交易编号，对外展示，唯一 */
    private String tradeNo;

    private Long productId;

    private Long buyerId;

    private Long sellerId;

    /** 成交价（价格快照） */
    private BigDecimal price;

    private TradeStatus status;

    // ---------------- 2026-11-18 迭代十：模拟支付 ----------------

    /** 支付状态（与 status 正交：交易状态机不变，支付是独立维度） */
    private TradePayStatus payStatus;

    /** 支付方式：WECHAT / ALIPAY / CAMPUS_CARD */
    private String payMethod;

    /** 模拟支付单号（PAY + 毫秒时间戳 + 3 位随机 = 22 字符，列宽 32） */
    private String payNo;

    /** 支付时间 */
    private LocalDateTime payTime;

    /** 买家留言 */
    private String remark;

    private String cancelReason;

    // ---------------- 违约与售后处理（L1，2026-11-18 新增） ----------------

    /** 取消类型：MUTUAL-协商取消（默认，历史数据即此口径）/ BREACH-违约取消 */
    private TradeCancelType cancelType;

    /** 违约方（仅 cancelType=BREACH 时有值；由申报方指出、管理员最终确认） */
    private BreachParty breachBy;

    /** 违约原因 / 申报说明（仅 BREACH 时有值） */
    private String breachReason;

    private LocalDateTime acceptTime;

    private LocalDateTime completeTime;

    private LocalDateTime cancelTime;
}
