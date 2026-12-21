package com.campus.market.enums;

import lombok.Getter;

/**
 * 举报处理状态 —— 举报功能（2026-11-18）。
 *
 * <pre>
 * PENDING ──管理员通过──▶ ACCEPTED（举报成立：商品置 OFF_SHELF 下架）
 *    └────管理员驳回──▶ REJECTED（举报不成立：商品状态不动）
 * </pre>
 *
 * <p>只有 PENDING 可被处理；已处理的记录不可再改（重复处理 409）—— 与"违约只判定一次"同口径：
 * 处理结果要能作为事后追溯的依据，不能因为再点一次就翻转。
 */
@Getter
public enum ReportStatus {

    /** 待管理员处理 */
    PENDING("待处理"),

    /** 举报成立（处理时商品被下架） */
    ACCEPTED("举报成立"),

    /** 举报不成立（商品未受影响） */
    REJECTED("举报不成立");

    private final String label;

    ReportStatus(String label) {
        this.label = label;
    }
}
