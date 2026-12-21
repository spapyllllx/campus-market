package com.campus.market.controller;

import com.campus.market.common.PageResult;
import com.campus.market.common.Result;
import com.campus.market.dto.EvidenceCreateRequest;
import com.campus.market.dto.TradeAfterSaleRequest;
import com.campus.market.dto.TradeAlertVO;
import com.campus.market.dto.TradeCancelRequest;
import com.campus.market.dto.TradeCreateRequest;
import com.campus.market.dto.TradeEvidenceVO;
import com.campus.market.dto.TradePayRequest;
import com.campus.market.dto.TradeQuery;
import com.campus.market.dto.TradeVO;
import com.campus.market.service.TradeService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;

import java.util.List;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 交易接口 —— P11（接口契约 §8.10）。
 *
 * <p>六个接口：发起交易、我的交易列表、交易详情、卖家确认、完成、取消。
 * （2026-11-18 状态机简化：原「进入交易 start」接口删除，卖家确认后直接进入交易中。）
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

    /**
     * 交易下架提醒（2026-11-20 迭代十五，接口契约 §8.10.11）：
     * 我参与中（PENDING/ACCEPTED/TRADING）但商品已被下架的交易，供前端弹窗轮询。
     * <p>字面量路径精确匹配优先于 {@code /{id}} 模板（与 {@code /products/my} 同一处理方式）。
     */
    @GetMapping("/off-shelf-alerts")
    public Result<List<TradeAlertVO>> offShelfAlerts() {
        return Result.ok(tradeService.listOffShelfAlerts());
    }

    /** 交易详情（仅买卖双方可见；非参与者 403、不存在 410）。 */
    @GetMapping("/{id}")
    public Result<TradeVO> detail(@PathVariable Long id) {
        return Result.ok(tradeService.detail(id));
    }

    /** 卖家确认：{@code PENDING → TRADING}（2026-11-18 起不再经过 ACCEPTED），同事务把商品置「交易中」。 */
    @PostMapping("/{id}/accept")
    public Result<TradeVO> accept(@PathVariable Long id) {
        return Result.ok("已确认交易，进入交易中", tradeService.accept(id));
    }

    /** 确认收货（仅买家）：{@code TRADING → COMPLETED}，同事务把商品置「已售出」。卖家调用 → 403。 */
    @PostMapping("/{id}/complete")
    public Result<TradeVO> complete(@PathVariable Long id) {
        return Result.ok("已确认收货，交易完成", tradeService.complete(id));
    }

    /**
     * 取消交易：{@code PENDING/ACCEPTED/TRADING → CANCELLED}。任一方均可；body 可省略。
     * <p>2026-11-18 L1 违约申报：body 携带 {@code breachParty: "BUYER"|"SELLER"} 时标记为违约取消
     * （cancel_type=BREACH）并记录违约方；仅 TRADING/存量 ACCEPTED 可申报（PENDING 带 breachParty → 409）。
     * 申报不扣分 —— 扣分由管理员确认（POST /admin/transactions/{id}/breach）后统一触发。
     */
    @PostMapping("/{id}/cancel")
    public Result<TradeVO> cancel(@PathVariable Long id,
                                  @RequestBody(required = false) TradeCancelRequest request) {
        return Result.ok("交易已取消", tradeService.cancel(id, request));
    }

    /**
     * 模拟支付（2026-11-18 迭代十）：仅买家，TRADING/ACCEPTED 且未支付可付；
     * body: {"payMethod": "WECHAT|ALIPAY|CAMPUS_CARD"}。交易状态机不变，重复支付 409。
     */
    @PostMapping("/{id}/pay")
    public Result<TradeVO> pay(@PathVariable Long id, @RequestBody TradePayRequest request) {
        return Result.ok("支付成功", tradeService.pay(id, request));
    }

    /**
     * 售后违约申报（2026-11-19 新增，契约 §8.10.10）：交易已完成（买家已支付并确认收货）后，
     * 任一方申报"货不对板 / 虚假发货 / 到手刀"等违约情形。
     * body: {"breachParty": "BUYER|SELLER", "reason": "情况说明（必填）"}。
     * 申报只落记录，不改交易状态、不动商品、不扣分 —— 扣分由管理员确认（与取消违约同一入口）。
     */
    @PostMapping("/{id}/after-sale")
    public Result<TradeVO> declareAfterSale(@PathVariable Long id, @RequestBody TradeAfterSaleRequest request) {
        return Result.ok("售后申报已提交，请等待管理员处理", tradeService.declareAfterSale(id, request));
    }

    // ------------------------------------------------------------------ 证据补充（2026-11-20）

    /**
     * 提交违约/售后证据（2026-11-20 新增）：仅交易参与方；仅已申报违约的交易。
     * body: {"content": "证据说明（必填 ≤500 字）", "images": ["本站图片URL", ...]（选填 ≤3 张）}。
     * 每方每交易最多 5 条；证据只是管理员判定参考，不改交易状态、不动信誉分。
     */
    @PostMapping("/{id}/evidence")
    public Result<TradeEvidenceVO> addEvidence(@PathVariable Long id, @RequestBody EvidenceCreateRequest request) {
        return Result.ok("证据已提交，管理员将在违约处理时查看", tradeService.addEvidence(id, request));
    }

    /** 查看本笔交易的证据列表（参与方；按提交时间正序）。 */
    @GetMapping("/{id}/evidence")
    public Result<java.util.List<TradeEvidenceVO>> listEvidence(@PathVariable Long id) {
        return Result.ok(tradeService.listEvidenceForCurrentUser(id));
    }
}
