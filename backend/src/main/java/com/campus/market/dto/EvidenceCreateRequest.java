package com.campus.market.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.util.List;

/**
 * 违约/售后证据补充请求（2026-11-20）。
 *
 * <p>文字说明必填（证据必须能自解释，管理员不能靠猜）；图片选填 ≤3 张，
 * URL 须先经 {@code POST /products/images} 上传获得（前端 ImageUploader 已封装）。
 */
@Data
public class EvidenceCreateRequest {

    /** 证据说明（必填，≤500 字） */
    @NotBlank(message = "证据说明不能为空")
    @Size(max = 500, message = "证据说明不能超过 500 字")
    private String content;

    /** 证据图片 URL 数组（选填，≤3 张，本站上传地址） */
    @Size(max = 3, message = "证据图片最多 3 张")
    private List<String> images;
}
