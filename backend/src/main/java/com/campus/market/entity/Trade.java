package com.campus.market.entity;

import com.baomidou.mybatisplus.annotation.TableName;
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

    /** 买家留言 */
    private String remark;

    private String cancelReason;

    private LocalDateTime acceptTime;

    private LocalDateTime completeTime;

    private LocalDateTime cancelTime;
}
