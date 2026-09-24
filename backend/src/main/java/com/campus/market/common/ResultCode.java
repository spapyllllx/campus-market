package com.campus.market.common;

import lombok.Getter;

/**
 * 统一业务状态码。
 *
 * <p>HTTP 状态码表达"传输层"结果，业务状态码表达"应用层"结果。
 * 前端一律先看 code == 200 判定成功，再看 data；不要用 HTTP 200/400 猜业务成败。
 */
@Getter
public enum ResultCode {

    SUCCESS(200, "操作成功"),

    /* ---- 4xx：调用方的问题 ---- */
    PARAM_ERROR(400, "参数错误"),
    UNAUTHORIZED(401, "未登录或登录已失效"),
    FORBIDDEN(403, "没有权限执行该操作"),
    NOT_FOUND(404, "资源不存在"),
    METHOD_NOT_ALLOWED(405, "请求方法不被允许"),
    CONFLICT(409, "数据冲突，操作未生效"),
    DATA_NOT_EXIST(410, "数据不存在或已被删除"),

    /* ---- 5xx：服务端的问题 ---- */
    ERROR(500, "服务器内部错误"),
    DB_ERROR(501, "数据库访问异常"),
    AGENT_ERROR(502, "AI 审核服务异常，已转入人工复核");

    private final int code;
    private final String message;

    ResultCode(int code, String message) {
        this.code = code;
        this.message = message;
    }
}
