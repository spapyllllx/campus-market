package com.campus.market.controller;

import com.campus.market.common.PageResult;
import com.campus.market.common.Result;
import com.campus.market.dto.ReviewCreateRequest;
import com.campus.market.dto.ReviewQuery;
import com.campus.market.dto.ReviewUpdateRequest;
import com.campus.market.dto.ReviewVO;
import com.campus.market.service.ReviewService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 评价接口 —— P13（接口契约 §8.11）。
 *
 * <p>两个接口：创建评价、我的评价列表。
 *
 * <p><b>鉴权</b>：全部落在 {@code anyRequest().authenticated()} 内，
 * <b>不新增任何白名单、不动 {@code SecurityConfig}</b>（§8.11 注）。
 *
 * <p><b>Controller 零业务判断</b>（总指令第二十九条）：只绑定参数、套统一返回、把服务层定好的结果
 * 翻成提示文案。能否评价、谁是买卖双方、防重复防伪造，全部在 {@code ReviewServiceImpl}。
 */
@RestController
@RequestMapping("/reviews")
@RequiredArgsConstructor
public class ReviewController {

    private final ReviewService reviewService;

    /**
     * 创建评价（仅交易参与方、交易须 COMPLETED、每笔交易每人限评一次）。
     * <pre>POST /api/reviews  body: {"tradeId": 12, "rating": 5, "content": "东西很好，交易愉快"}</pre>
     */
    @PostMapping
    public Result<ReviewVO> create(@RequestBody ReviewCreateRequest request) {
        return Result.ok("评价已提交", reviewService.create(request));
    }

    /**
     * 我的评价列表（我是评价人或被评价人都算），按评价时间倒序分页。
     * <pre>GET /api/reviews?pageNum=1&amp;pageSize=10&amp;role=written&amp;rating=5&amp;productId=34</pre>
     */
    @GetMapping
    public Result<PageResult<ReviewVO>> list(ReviewQuery query) {
        return Result.ok(reviewService.listMine(query));
    }

    /**
     * 修改自己的评价（2026-11-18 新增）：仅评价人本人；可改评分 / 内容 / 晒图，
     * 交易与被评价人沿用原记录不可改；内容重过自动审核；改分后同事务重算被评价人信誉分。
     * <pre>PUT /api/reviews/{id}  body: {"rating": 2, "content": "...", "images": [...]}</pre>
     */
    @PutMapping("/{id}")
    public Result<ReviewVO> update(@PathVariable Long id, @RequestBody ReviewUpdateRequest request) {
        return Result.ok("评价已更新", reviewService.update(id, request));
    }

    /**
     * 删除自己的评价（2026-11-18 新增）：仅评价人本人；逻辑删除；
     * 删除后同事务重算被评价人信誉分（该评价对分数的贡献消失）。
     * 注意：删除后不可对同一笔交易重新评价（防"评了删、删了评"刷分，见 §8.11）。
     * <pre>DELETE /api/reviews/{id}</pre>
     */
    @DeleteMapping("/{id}")
    public Result<Void> delete(@PathVariable Long id) {
        reviewService.delete(id);
        return Result.ok("评价已删除", null);
    }
}
