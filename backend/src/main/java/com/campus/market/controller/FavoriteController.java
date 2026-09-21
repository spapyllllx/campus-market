package com.campus.market.controller;

import com.campus.market.common.PageQuery;
import com.campus.market.common.PageResult;
import com.campus.market.common.Result;
import com.campus.market.dto.ProductVO;
import com.campus.market.service.FavoriteService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 收藏接口 —— P6（对应接口契约 8.6）。
 *
 * <p>三个接口，全部需要登录（白名单只放行 GET，所以它们天然落在
 * {@code anyRequest().authenticated()} 里，{@code SecurityConfig} 无需改动）：
 * <pre>
 *   POST   /api/products/{id}/favorite   收藏（幂等）
 *   DELETE /api/products/{id}/favorite   取消收藏（幂等）
 *   GET    /api/favorites                我的收藏（分页）
 * </pre>
 *
 * <p>为什么单独一个 Controller 而不是塞进 {@code ProductController}：
 * 与 {@code ProductImageController} 同样的理由 —— 「谁在做什么」比「路径前缀相同」更重要。
 * 本类的两个写接口虽然路径挂在 {@code /products/{id}} 下，但它们操作的主体是<b>收藏关系</b>。
 *
 * <p>Controller 里没有任何业务判断（总指令第二十九条）：可不可以收藏、计数怎么变、
 * 幂等怎么处理，全在 {@link FavoriteService}。
 */
@RestController
@RequiredArgsConstructor
public class FavoriteController {

    private final FavoriteService favoriteService;

    /** 收藏商品（幂等：重复收藏仍返回成功，不会产生第二条收藏记录） */
    @PostMapping("/products/{id}/favorite")
    public Result<ProductVO> add(@PathVariable Long id) {
        return Result.ok("已加入收藏", favoriteService.add(id));
    }

    /** 取消收藏（幂等：未收藏时同样返回成功） */
    @DeleteMapping("/products/{id}/favorite")
    public Result<ProductVO> remove(@PathVariable Long id) {
        return Result.ok("已取消收藏", favoriteService.remove(id));
    }

    /** 我的收藏（分页，按收藏时间倒序；不接受 userId 参数，只能查自己的） */
    @GetMapping("/favorites")
    public Result<PageResult<ProductVO>> my(PageQuery pageQuery) {
        return Result.ok(favoriteService.listMy(pageQuery));
    }
}
