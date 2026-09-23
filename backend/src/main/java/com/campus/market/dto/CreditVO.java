package com.campus.market.dto;

import lombok.Data;

/**
 * 用户信誉明细 VO —— P14（接口契约 §8.12）。
 *
 * <p><b>只暴露统计口径，不暴露任何隐私字段</b>（无手机号 / 邮箱 / 学号），
 * 因为 {@code GET /users/{id}/credit} 对任何已登录用户可见 —— 信誉分本来就是
 * 平台上的公开旁证（商品详情页、会话列表、管理员审核台都在显示它）。
 *
 * <p><b>信誉分只能由后端计算，前端不得写入</b>：本 VO 是只读投影，
 * 唯一权威来源是 {@code user_credit} 表，而它又是从 {@code review} / {@code trade}
 * 两张事实表全量重算出来的派生结果。
 */
@Data
public class CreditVO {

    private Long userId;

    private String nickname;

    /** 信誉分 0~100，默认 100 */
    private Integer creditScore;

    /** 收到的评价数 */
    private Integer receivedReviews;

    /** 收到的评分总和（与 receivedReviews 一起可独立复算平均分，便于对账） */
    private Integer totalRating;

    /** 平均分（1~5，保留一位小数由前端格式化）；未收到评价时为 null */
    private Double averageRating;

    /** 收到的好评数（4~5 星） */
    private Integer goodReviews;

    /** 收到的差评数（1~2 星） */
    private Integer badReviews;

    /** 累计交易次数（不含已取消） */
    private Integer totalTrades;

    /** 完成交易次数 */
    private Integer completedTrades;

    /** 取消交易次数 */
    private Integer cancelledTrades;
}
