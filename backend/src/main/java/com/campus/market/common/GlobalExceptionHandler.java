package com.campus.market.common;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.ConstraintViolationException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.validation.BindException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import java.util.stream.Collectors;

/**
 * 全局异常处理器 —— P1 遗留问题（BusinessException 无人接管，抛出即 HTTP 500 裸栈）的收口。
 *
 * <p>三条原则：
 * <ol>
 *   <li><b>业务异常不打堆栈</b>：参数错、没权限、状态不对都是"预期内的失败"，
 *       打成 ERROR 会淹没真正的系统故障。只记 debug/warn。</li>
 *   <li><b>未知异常必打堆栈</b>：这是唯一能定位线上问题的线索，必须完整记录。</li>
 *   <li><b>响应体一律是 {@link Result}</b>：HTTP 状态码取业务码（401/403/400/500），
 *       前端无论走 success 还是 error 分支都能拿到同样的结构。</li>
 * </ol>
 */
@Slf4j
@RestControllerAdvice
public class GlobalExceptionHandler {

    /** 业务异常：可预期的失败，直接转成对应业务码 */
    @ExceptionHandler(BusinessException.class)
    public ResponseEntity<Result<Void>> handleBusinessException(BusinessException e, HttpServletRequest request) {
        log.warn("[business] {} {} -> code={}, msg={}",
                request.getMethod(), request.getRequestURI(), e.getCode(), e.getMessage());
        return ResponseEntity.status(toHttpStatus(e.getCode())).body(Result.fail(e.getCode(), e.getMessage()));
    }

    /** @Valid 校验请求体失败：拼出第一个字段错误给用户看，不要把整段 Bean 校验信息抛出去 */
    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<Result<Void>> handleValidException(MethodArgumentNotValidException e) {
        String message = e.getBindingResult().getFieldErrors().stream()
                .map(error -> error.getField() + "：" + error.getDefaultMessage())
                .collect(Collectors.joining("；"));
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                .body(Result.fail(ResultCode.PARAM_ERROR.getCode(), defaultIfBlank(message, ResultCode.PARAM_ERROR.getMessage())));
    }

    /** 表单/查询参数绑定失败 */
    @ExceptionHandler(BindException.class)
    public ResponseEntity<Result<Void>> handleBindException(BindException e) {
        String message = e.getBindingResult().getFieldErrors().stream()
                .map(error -> error.getField() + "：" + error.getDefaultMessage())
                .collect(Collectors.joining("；"));
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                .body(Result.fail(ResultCode.PARAM_ERROR.getCode(), defaultIfBlank(message, ResultCode.PARAM_ERROR.getMessage())));
    }

    /** 单参数校验失败（如 @RequestParam @NotBlank） */
    @ExceptionHandler(ConstraintViolationException.class)
    public ResponseEntity<Result<Void>> handleConstraintViolation(ConstraintViolationException e) {
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                .body(Result.fail(ResultCode.PARAM_ERROR.getCode(), e.getMessage()));
    }

    /** 必填参数缺失 */
    @ExceptionHandler(MissingServletRequestParameterException.class)
    public ResponseEntity<Result<Void>> handleMissingParam(MissingServletRequestParameterException e) {
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                .body(Result.fail(ResultCode.PARAM_ERROR.getCode(), "缺少必填参数：" + e.getParameterName()));
    }

    /** 请求体不是合法 JSON（前端传错 Content-Type / 手写了坏 JSON 时很常见） */
    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<Result<Void>> handleNotReadable(HttpMessageNotReadableException e) {
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                .body(Result.fail(ResultCode.PARAM_ERROR.getCode(), "请求体格式不正确"));
    }

    /**
     * 查询参数类型不匹配 —— 典型场景：{@code ?status=NOT_A_STATUS} 传了非法枚举值。
     * 不加这一条会被兜底处理器当成未知异常记 ERROR 堆栈并返回 500，
     * 但它分明是调用方参数问题，应该是 400。
     */
    @ExceptionHandler(org.springframework.web.method.annotation.MethodArgumentTypeMismatchException.class)
    public ResponseEntity<Result<Void>> handleTypeMismatch(
            org.springframework.web.method.annotation.MethodArgumentTypeMismatchException e) {
        String message = "参数 " + e.getName() + " 的值不合法";
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                .body(Result.fail(ResultCode.PARAM_ERROR.getCode(), message));
    }

    /** 兜底：任何没预料到的异常，记完整堆栈，对外只给一句通用提示（不泄露内部细节） */
    @ExceptionHandler(Exception.class)
    public ResponseEntity<Result<Void>> handleException(Exception e, HttpServletRequest request) {
        log.error("[system] {} {} 发生未处理异常", request.getMethod(), request.getRequestURI(), e);
        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                .body(Result.fail(ResultCode.ERROR.getCode(), ResultCode.ERROR.getMessage()));
    }

    /**
     * 业务码 → HTTP 状态码。
     * 业务码本身就在 400/401/403/404/409/410/500/501/502 范围内可直接用；
     * 超出范围的（万一有人塞个 200 或负数）统一降级成 500，避免 ResponseEntity 抛
     * IllegalArgumentException 造成"异常处理里又出异常"。
     */
    private int toHttpStatus(int code) {
        if (code >= 400 && code <= 599) {
            return code;
        }
        return HttpStatus.INTERNAL_SERVER_ERROR.value();
    }

    private String defaultIfBlank(String value, String fallback) {
        return (value == null || value.isBlank()) ? fallback : value;
    }
}
