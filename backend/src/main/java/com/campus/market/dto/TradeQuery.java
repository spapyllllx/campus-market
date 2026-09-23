package com.campus.market.dto;

import com.campus.market.common.PageQuery;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 我的交易列表查询入参 —— P11（接口契约 §8.10.3）。
 *
 * <p>继承 {@link PageQuery} 获得 {@code pageNum} / {@code pageSize}（边界：<1 归 1、>100 截断）。
 *
 * <p>三个可选筛选：
 * <ul>
 *   <li>{@code role}：{@code initiated}（我发起的 = 我是买家）/ {@code received}（我收到的 = 我是卖家）；
 *       不传 = 买 + 卖双向；传其它值 → 400（不静默忽略）。</li>
 *   <li>{@code status}：交易状态枚举名（PENDING/ACCEPTED/TRADING/COMPLETED/CANCELLED）；传非法值 → 400。</li>
 *   <li>{@code productId}：只看"某件商品"的我的交易。详情页 / 聊天页需要按商品定位当前这笔交易，
 *       故在最小必要范围内加这一个筛选（P12 的完整"我的交易"列表页仍不做）。</li>
 * </ul>
 *
 * <p>无论怎么筛，"我的"这条底线恒成立：结果集只能是 {@code buyer_id = 我} 或 {@code seller_id = 我} 的行，
 * 前端无法通过参数看到别人的交易（服务层硬约束，AUTH-02）。
 */
@Data
@EqualsAndHashCode(callSuper = true)
public class TradeQuery extends PageQuery {

    /** initiated=我发起的 / received=我收到的 / 空=双向 */
    private String role;

    /** 交易状态枚举名 */
    private String status;

    /** 只看某件商品的我的交易 */
    private Long productId;
}
