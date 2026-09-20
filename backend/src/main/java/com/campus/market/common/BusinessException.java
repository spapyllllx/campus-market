package com.campus.market.common;

import lombok.Getter;

/**
 * 业务异常：可预期的业务失败（参数不对、没权限、状态不允许流转等）。
 *
 * <p>与系统异常的区别：业务异常携带明确的 {@link ResultCode} 与面向用户的提示语，
 * 由全局异常处理器转成对应 code 返回，不打 ERROR 堆栈（P2 接入全局处理器）。
 */
@Getter
public class BusinessException extends RuntimeException {

    private final int code;

    public BusinessException(ResultCode resultCode) {
        super(resultCode.getMessage());
        this.code = resultCode.getCode();
    }

    public BusinessException(ResultCode resultCode, String message) {
        super(message);
        this.code = resultCode.getCode();
    }

    public BusinessException(String message) {
        super(message);
        this.code = ResultCode.PARAM_ERROR.getCode();
    }
}
