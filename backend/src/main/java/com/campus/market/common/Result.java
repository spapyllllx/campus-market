package com.campus.market.common;

import com.fasterxml.jackson.annotation.JsonIgnore;
import lombok.Data;

import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 统一响应包装 —— 所有业务接口的返回外层结构。
 *
 * <pre>
 * {
 *   "code": 200,
 *   "message": "操作成功",
 *   "data": { ... },
 *   "timestamp": "2026-09-20T20:30:00.123"
 * }
 * </pre>
 *
 * <p>约定：
 * <ul>
 *   <li>成功一律 code = 200，失败用 {@link ResultCode} 中的业务码；</li>
 *   <li>前端只判断 code === 200，不要把 message 当判断依据；</li>
 *   <li>data 可为对象、数组或 null。</li>
 * </ul>
 *
 * <p>与 P0 已有的 {@code GET /api/health} 的关系：health 是骨架自检接口，
 * 保持裸对象返回不套壳；P2 起新增的业务接口全部套用本结构。
 */
@Data
public class Result<T> implements Serializable {

    private static final long serialVersionUID = 1L;

    private int code;

    private String message;

    private T data;

    private LocalDateTime timestamp;

    public Result() {
        this.timestamp = LocalDateTime.now();
    }

    public Result(int code, String message, T data) {
        this.code = code;
        this.message = message;
        this.data = data;
        this.timestamp = LocalDateTime.now();
    }

    // ---------- 成功 ----------

    public static <T> Result<T> ok() {
        return new Result<>(ResultCode.SUCCESS.getCode(), ResultCode.SUCCESS.getMessage(), null);
    }

    public static <T> Result<T> ok(T data) {
        return new Result<>(ResultCode.SUCCESS.getCode(), ResultCode.SUCCESS.getMessage(), data);
    }

    public static <T> Result<T> ok(String message, T data) {
        return new Result<>(ResultCode.SUCCESS.getCode(), message, data);
    }

    // ---------- 失败 ----------

    public static <T> Result<T> fail(ResultCode resultCode) {
        return new Result<>(resultCode.getCode(), resultCode.getMessage(), null);
    }

    public static <T> Result<T> fail(ResultCode resultCode, String message) {
        return new Result<>(resultCode.getCode(), message, null);
    }

    public static <T> Result<T> fail(int code, String message) {
        return new Result<>(code, message, null);
    }

    /**
     * 便于调用方链式判断。
     *
     * <p>标注 @JsonIgnore：它只给服务端代码用，不能出现在响应体里 ——
     * 接口契约第二章定义的字段只有 code / message / data / timestamp，
     * 多一个 success 会让前端以为这是判断依据（与"只用 code===200 判断"的约定冲突）。
     */
    @JsonIgnore
    public boolean isSuccess() {
        return ResultCode.SUCCESS.getCode() == this.code;
    }
}
