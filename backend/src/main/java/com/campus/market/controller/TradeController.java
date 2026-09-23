package com.campus.market.controller;

import com.campus.market.common.PageResult;
import com.campus.market.common.Result;
import com.campus.market.dto.TradeCancelRequest;
import com.campus.market.dto.TradeCreateRequest;
import com.campus.market.dto.TradeQuery;
import com.campus.market.dto.TradeVO;
import com.campus.market.service.TradeService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 交易接口 —— P11（接口契约 §8.10）。
 *
 * <p>七个接口：发起交易、我的交易列表、交易详情、卖家确认、进入交易、完成、取消。
 *
 * <p><b>鉴权</b>：全部落在 {@code anyRequest().authenticated()} 内，
 * <b>不新增任何白名单、不动 {@code SecurityConfig}</b>（§8.10.1）。资源归属与状态流转由服务层硬校验。
 *
 * <p><b>Controller 零业务判断</b>（总指令第二十九条）：只绑定参数、套统一返回、把服务层定好的结果
 * 翻成提示文案。是否可发起、谁是买卖双方、能不能流转，全部在 {@code TradeServiceImpl}。
 */
@RestController
@RequestMapping("/trades")
@RequiredArgsConstructor
public class TradeController {

    private final TradeService tradeService;

    /**
     * 发起交易（仅买家）。
     * <pre>POST /api/trades  body: {"conversationId": 12, "productId": 34, "remark": "周末在东区面交可以吗"}</pre>
     */
    @PostMapping
    public Result<TradeVO> create(@RequestBody TradeCreateRequest request) {
        return Result.ok("交易已发起，等待卖家确认", tradeService.create(request));
    }

    /**
     * 我的交易列表（我是买家或卖家都算），按创建时间倒序分页。
     * <pre>GET /api/trades?pageNum=1&amp;pageSize=10&amp;role=initiated&amp;status=PENDING&amp;productId=34</pre>
     */
    @GetMapping
    public Result<PageResult<TradeVO>> list(TradeQuery query) {
        return Result.ok(tradeService.listMine(query));
    }

    /** 交易详情（仅买卖双方可见；非参与者 403、不存在 410）。 */
    @GetMapping("/{id}")
    public Result<TradeVO> detail(@PathVariable Long id) {
        return Result.ok(tradeService.detail(id));
    }

    /** 卖家确认：{@code PENDING → ACCEPTED}，同事务把商品置「交易中」。 */
    @PostMapping("/{id}/accept")
    public Result<TradeVO> accept(@PathVariable Long id) {
        return Result.ok("已确认交易", tradeService.accept(id));
    }

    /** 卖家进入交易（线下交付开始）：{@code ACCEPTED → TRADING}。 */
    @PostMapping("/{id}/start")
    public Result<TradeVO> start(@PathVariable Long id) {
        return Result.ok("交易进行中", tradeService.start(id));
    }

    /** 完成交易：{@code TRADING → COMPLETED}，同事务把商品置「已售出」。买卖任一方均可。 */
    @PostMapping("/{id}/complete")
    public Result<TradeVO> complete(@PathVariable Long id) {
        return Result.ok("交易已完成", tradeService.complete(id));
    }

    /** 取消交易：{@code PENDING/ACCEPTED/TRADING → CANCELLED}。任一方均可；body 可省略。 */
    @PostMapping("/{id}/cancel")
    public Result<TradeVO> cancel(@PathVariable Long id,
                                  @RequestBody(required = false) TradeCancelRequest request) {
        return Result.ok("交易已取消", tradeService.cancel(id, request));
    }
}
