package com.campus.market.dto;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 图片上传结果 —— {@code POST /products/images} 的返回体。
 *
 * <p>只回传前端真正需要的三样东西：可用 URL、原始文件名、字节数。
 * 不回传磁盘绝对路径（那是服务端实现细节，泄露出去没有好处）。
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class ImageUploadVO {

    /** 可直接用于 <img src> 的地址，形如 /api/uploads/products/20260921/xxxx.jpg */
    private String url;

    /** 客户端原始文件名（仅用于回显，不参与服务端存储命名） */
    private String originalName;

    /** 文件字节数 */
    private Long size;
}
