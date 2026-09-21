package com.campus.market.controller;

import com.campus.market.common.Result;
import com.campus.market.dto.ImageUploadVO;
import com.campus.market.dto.ProductVO;
import com.campus.market.service.ImageStorageService;
import com.campus.market.service.ProductService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/**
 * 商品图片上传接口（P4）。
 *
 * <p><b>为什么是两个接口，而不是一个：</b>发布流程里有个天然的先后问题 ——
 * 商品 id 在提交表单之前并不存在，所以"先上传拿到 URL、再把 URL 随表单一起提交"是唯一顺的路。
 * 于是拆成：
 * <ol>
 *   <li>{@code POST /products/images} —— <b>通用上传</b>：只落盘、返回 URL，不绑定商品。
 *       发布页与编辑页都用它（编辑页也可以用它换图，再随整表单 PUT 提交）；</li>
 *   <li>{@code POST /products/{id}/images} —— <b>上传并挂到商品</b>：一步到位追加到相册，
 *       供「我的商品」里对已有商品快捷加图的场景使用。</li>
 * </ol>
 * 两者共用同一个 {@link ImageStorageService}，存储与校验逻辑只有一份。
 *
 * <p>两者都需要登录（不在 SecurityConfig 白名单内，默认 {@code authenticated()}）；
 * 第二个还有商品归属校验（非本人 403，见 {@code ProductService#addImage}）。
 */
@RestController
@RequestMapping("/products")
@RequiredArgsConstructor
public class ProductImageController {

    private final ImageStorageService imageStorageService;
    private final ProductService productService;

    /**
     * 上传一张图片，返回可公开访问的 URL。
     * 前端拿到 URL 后，随商品表单的 {@code coverImage} / {@code images[]} 一起提交。
     */
    @PostMapping(value = "/images", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public Result<ImageUploadVO> upload(@RequestPart("file") MultipartFile file) {
        String url = imageStorageService.storeProductImage(file);
        return Result.ok("图片上传成功",
                new ImageUploadVO(url, file.getOriginalFilename(), file.getSize()));
    }

    /** 上传一张图片并直接追加到指定商品的相册（本人；商品不可编辑时 409） */
    @PostMapping(value = "/{id}/images", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public Result<ProductVO> uploadToProduct(@PathVariable Long id, @RequestPart("file") MultipartFile file) {
        return Result.ok("图片上传成功", productService.addImage(id, file));
    }
}
