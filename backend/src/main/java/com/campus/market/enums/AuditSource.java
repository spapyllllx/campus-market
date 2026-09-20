package com.campus.market.enums;

import lombok.Getter;

/**
 * 审核结论来源枚举（product_audit.audit_source，P7/P9 使用）。
 *
 * <p>区分「AI 判的」和「人判的」，是管理员复核与统计 AI 命中率的基础。
 */
@Getter
public enum AuditSource {

    AI("AI审核"),
    MANUAL("人工审核");

    private final String label;

    AuditSource(String label) {
        this.label = label;
    }
}
