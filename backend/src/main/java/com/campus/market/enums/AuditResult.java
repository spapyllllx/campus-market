package com.campus.market.enums;

import lombok.Getter;

/**
 * 审核结论枚举。
 *
 * <p>既是 Agent 的输出 result 取值（P8），也是 product_audit 表的 audit_result / final_result 取值。
 *
 * <p>风险阈值（0~100）由后端 ProductAuditService 统一管理，
 * 前端不得持有阈值、不得自行判断通过与否（总指令第十二条）。
 */
@Getter
public enum AuditResult {

    PASS("通过，低风险"),
    REJECT("拒绝，违规"),
    MANUAL_REVIEW("转人工复核，无法确定");

    private final String label;

    AuditResult(String label) {
        this.label = label;
    }
}
