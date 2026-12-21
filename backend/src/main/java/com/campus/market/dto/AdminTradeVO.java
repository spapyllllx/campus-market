package com.campus.market.dto;

import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 管理员视角的交易行 —— 违约与售后处理（2026-11-18）。
 *
 * <p>为什么不复用 {@link TradeVO}：TradeVO 含大量"当前用户能不能点"的推导
 * （canAccept / canCancel / canReview / role ...），管理员既不是买家也不是卖家，
 * 这些字段全无意义且容易误导。管理端只要**事实**：谁买谁卖、什么状态、违约申报说了什么、
 * 有没有被确认过。
 */
@Data
public class AdminTradeVO {

    private Long id;
    private String tradeNo;

    private Long productId;
    private String productTitle;

    private BigDecimal price;

    private String status;
    private String statusLabel;

    // ---------------- 买卖双方 ----------------

    private Long buyerId;
    private String buyerNickname;

    private Long sellerId;
    private String sellerNickname;

    // ---------------- 违约申报信息 ----------------

    /** MUTUAL / BREACH（历史数据为 null 时按 MUTUAL 口径下发） */
    private String cancelType;
    private String cancelTypeLabel;

    /** BUYER / SELLER（仅 BREACH 时有值） */
    private String breachBy;
    private String breachByLabel;

    /** 违约方用户ID / 昵称（由 breachBy 与买卖双方推导，便于直接展示"扣谁的分"） */
    private Long breachedUserId;
    private String breachedNickname;

    /** 违约原因 / 申报说明 */
    private String breachReason;

    private String cancelReason;
    private LocalDateTime cancelTime;

    /** 管理员是否已确认违约（= credit_log 里是否已有该交易的 TRANSACTION_BREACH 记录） */
    private boolean breachConfirmed;

    /** 本次确认将扣减的分数（正数展示；仅 BREACH 且未确认时有参考意义） */
    private Integer deduction;

    private LocalDateTime createTime;

    /**
     * 交易最后更新时间（2026-11-19 新增）：售后申报（COMPLETED 交易）没有 cancelTime，
     * 前端"申报时间"列用 cancelTime 优先、updateTime 兜底展示。
     */
    private LocalDateTime updateTime;
}
