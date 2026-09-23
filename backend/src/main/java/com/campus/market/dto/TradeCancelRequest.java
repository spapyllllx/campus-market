package com.campus.market.dto;

import lombok.Data;

/**
 * 取消交易入参 —— P11（接口契约 §8.10.2）。
 *
 * <p>取消原因可选（≤255 字）。请求体可以整个省略：{@code POST /trades/{id}/cancel} 不带 body 也能取消。
 */
@Data
public class TradeCancelRequest {

    /** 取消原因（可选，≤255 字） */
    private String reason;
}
