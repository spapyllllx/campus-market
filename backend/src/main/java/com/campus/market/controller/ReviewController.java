package com.campus.market.controller;

import com.campus.market.common.PageResult;
import com.campus.market.common.Result;
import com.campus.market.dto.ReviewCreateRequest;
import com.campus.market.dto.ReviewQuery;
import com.campus.market.dto.ReviewVO;
import com.campus.market.service.ReviewService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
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
}
