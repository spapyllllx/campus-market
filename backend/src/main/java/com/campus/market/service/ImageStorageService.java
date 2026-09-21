package com.campus.market.service;

import org.springframework.web.multipart.MultipartFile;

/**
 * 图片存储服务 —— P4。
 *
 * <p>职责单一：把上传的文件安全地落到本机磁盘，返回可公开访问的 URL。
 * <b>不</b>负责与商品关联（那是 ProductService 的事），便于后续换存储实现（如需接对象存储）时只改这一处。
 *
 * <p>强制校验（任务书要求「类型/大小校验」）：
 * <ol>
 *   <li>文件非空、大小 ≤ {@code campus.upload.max-size}；</li>
 *   <li>声明 Content-Type 必须是 image/*；</li>
 *   <li><b>按魔术字节嗅探真实格式</b> —— 只信客户端声明的类型等于没校验，
 *       把 .txt 改名成 .jpg、或伪造 Content-Type 都能混进来（P4 集成测试专门覆盖了这条）。</li>
 * </ol>
 */
public interface ImageStorageService {

    /**
     * 保存一张商品图片。
     *
     * @param file 上传的文件（multipart）
     * @return 可直接给前端用的 URL，形如 {@code /api/uploads/products/20260921/xxxx.jpg}
     * @throws com.campus.market.common.BusinessException 400 —— 文件为空 / 超限 / 非图片格式
     */
    String storeProductImage(MultipartFile file);
}
