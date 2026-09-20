package com.campus.market.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 用户信誉实体 —— 表 user_credit。
 *
 * <p>信誉分的唯一权威来源（user 表不再冗余 credit_score）。
 * 信誉分只能由后端计算：5星+2 / 4星+1 / 3星0 / 2星-1 / 1星-2，范围 0~100，默认 100。
 * 用户注册时须同步初始化本表一行（P2 落地）。
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("user_credit")
public class UserCredit extends BaseEntity {

    private Long userId;

    /** 信誉分 0~100，默认 100 */
    private Integer creditScore;

    /** 累计交易次数（不含已取消） */
    private Integer totalTrades;

    /** 完成交易次数 */
    private Integer completedTrades;

    /** 取消交易次数 */
    private Integer cancelledTrades;

    /** 收到的评价数 */
    private Integer receivedReviews;

    /** 收到的评分总和，用于算平均分 */
    private Integer totalRating;

    /** 收到的好评数（4~5星） */
    private Integer goodReviews;

    /** 收到的差评数（1~2星） */
    private Integer badReviews;

    /** 平均分 = totalRating / receivedReviews，未收到评价时为 null */
    public Double getAverageRating() {
        if (receivedReviews == null || receivedReviews == 0) {
            return null;
        }
        return totalRating * 1.0 / receivedReviews;
    }
}
