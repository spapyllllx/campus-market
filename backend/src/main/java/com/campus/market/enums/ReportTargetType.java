package com.campus.market.enums;

import lombok.Getter;

/**
 * 举报对象类型 —— 举报功能（2026-11-18）。
 *
 * <p>当前只开放商品举报（{@code PRODUCT}）：商品虚假信息、违禁品、价格欺诈等。
 * 用户之间的骚扰走会话内的沟通记录 + 交易违约通道，不落本枚举（预留扩展位）。
 */
@Getter
public enum ReportTargetType {

    /** 举报对象是商品（target_id = 商品ID） */
    PRODUCT("商品");

    private final String label;

    ReportTargetType(String label) {
        this.label = label;
    }
}
