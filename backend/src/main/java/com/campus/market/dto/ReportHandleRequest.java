package com.campus.market.dto;

import lombok.Data;

/**
 * 管理员处理举报入参 —— 举报功能（2026-11-18）。
 *
 * <p>{@code action} 只用两个值，语义比传"目标状态"更直白：
 * <ul>
 *   <li>{@code ACCEPT} → 举报成立：记录置 {@code ACCEPTED}，并把商品下架（{@code OFF_SHELF}）；</li>
 *   <li>{@code REJECT} → 举报不成立：记录置 {@code REJECTED}，商品状态不动。</li>
 * </ul>
 * 其余值一律 400（不静默映射成"驳回"—— 那会把管理员的误操作变成对举报人的否定）。
 */
@Data
public class ReportHandleRequest {

    /** ACCEPT / REJECT */
    private String action;

    /** 处理备注（选填，≤255 字；会展示给管理员自己复核时看） */
    private String note;
}
