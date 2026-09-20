package com.campus.market.enums;

import lombok.Getter;

/**
 * 风险等级枚举（Agent 输出 riskLevel，P8 使用）。
 */
@Getter
public enum RiskLevel {

    LOW("低风险"),
    MEDIUM("中风险"),
    HIGH("高风险");

    private final String label;

    RiskLevel(String label) {
        this.label = label;
    }

    /**
     * 由风险分推导等级。阈值集中在此处，避免散落到前端与各 Service。
     * 规则：&lt;30 低风险；30~69 中风险；≥70 高风险。
     */
    public static RiskLevel fromScore(int riskScore) {
        if (riskScore >= 70) {
            return HIGH;
        }
        if (riskScore >= 30) {
            return MEDIUM;
        }
        return LOW;
    }
}
