package com.campus.market.dto;

import com.campus.market.common.PageQuery;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 管理员交易列表查询入参 —— 违约与售后处理（2026-11-18）。
 *
 * <p>管理员视角看「全部交易」，与用户侧 {@link TradeQuery} 的区别：
 * 不带"我的"约束，而是按业务口径筛（状态 / 取消类型 / 是否已确认违约）。
 *
 * <p>三个可选筛选项：
 * <ul>
 *   <li>{@code status}：交易状态枚举名，支持逗号分隔多值（与用户侧同口径）；</li>
 *   <li>{@code cancelType}：{@code MUTUAL} / {@code BREACH}；传 {@code BREACH} 即"违约申报列表"；</li>
 *   <li>{@code breachConfirmed}：{@code true} 只看已确认（已扣分）/ {@code false} 只看待处理。
 *       只有 {@code cancelType} 非空时才生效 —— 未申报违约的交易谈不上"确认没确认"。</li>
 * </ul>
 */
@Data
@EqualsAndHashCode(callSuper = true)
public class AdminTradeQuery extends PageQuery {

    /** 交易状态枚举名，支持逗号分隔多值 */
    private String status;

    /** 取消类型枚举名：MUTUAL / BREACH */
    private String cancelType;

    /** 是否已确认违约（仅 cancelType 非空时生效） */
    private Boolean breachConfirmed;
}
