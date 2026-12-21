package com.campus.market.dto;

import lombok.Data;

/**
 * 管理员确认交易违约的返回对象 —— 违约与售后处理（L1，2026-11-18）。
 *
 * <p>一次确认的完整回执：违约方是谁、扣了多少分、扣完后信誉分是多少。
 * 演示链路「违约申报 → 管理员确认 → 信誉分下降 → credit_log 可查」的第三步直接读这里的
 * {@code creditScoreAfter}，第四步走 GET {@code /admin/credit-logs?refType=TRANSACTION&refId={id}}。
 */
@Data
public class AdminBreachVO {

    private Long tradeId;

    /** 交易编号（对外展示） */
    private String tradeNo;

    /** 取消类型枚举名（确认前提 = CANCELLED 且 BREACH） */
    private String cancelType;

    /** 违约方枚举名：BUYER / SELLER */
    private String breachBy;

    /** 违约方中文 */
    private String breachByLabel;

    /** 被扣分用户ID */
    private Long breachedUserId;

    /** 被扣分用户昵称 */
    private String breachedNickname;

    /** 本次扣减的分数（正数展示用，如 5 表示 -5 分） */
    private Integer deduction;

    /** 扣分后违约方的信誉分 */
    private Integer creditScoreAfter;
}
