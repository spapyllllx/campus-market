package com.campus.market.dto;

import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 交易视图对象 —— P11（接口契约 §8.10.4）。
 *
 * <p><b>两条设计原则</b>（与 §8.9 {@code ConversationVO} 同源）：
 * <ol>
 *   <li><b>相对当前用户的信息由后端推导</b>：{@code role} / {@code isBuyer} / {@code isSeller} /
 *       {@code peerId} / {@code peerNickname} 都是"从当前登录用户视角"算出来的。
 *       前端不该自己拿 {@code buyerId} 和本地用户 id 比 —— 一旦比较写错，
 *       按钮就会给错人（本项目 P5 在路径匹配上踩过同类"靠调用方判断"的坑）。</li>
 *   <li><b>可操作态由后端裁决</b>：{@code canAccept / canComplete / canCancel} 由服务层按
 *       状态机 + 角色算好。前端只负责"按后端说的显示按钮"，**不自行翻译状态机**
 *       （总指令第二十八条：流转必须由后端校验当前状态后执行）。这样即使前端写错，
 *       点击仍会被服务层 403/409 拦下，不会产生非法流转。
 *       （2026-11-18 状态机简化：原 {@code canStart}（卖家"开始交易"）随 start 接口一起删除。）</li>
 * </ol>
 *
 * <p>{@code status} 给枚举名（给程序判断），{@code statusLabel} 给中文（给用户看）——
 * 遵守本项目"状态一律显示可读文本，不得只显示枚举名"的纪律（总指令第二十七条）。
 */
@Data
public class TradeVO {

    private Long id;

    /** 交易编号（对外展示，唯一） */
    private String tradeNo;

    private Long productId;

    private String productTitle;

    /** 商品主图 URL（可为空） */
    private String productCover;

    /**
     * 商品发布类型：SALE-出售 / WANT-求购（2026-11-19 求购广场新增）。
     *
     * <p>它决定本笔交易里 {@code buyerId / sellerId} 的<b>语义</b>：
     * <pre>
     *   SALE：buyer = 买家，seller = 卖家
     *   WANT：buyer = 供货方（他发起会话并发起交易），seller = 需求方（求购帖发布者，他来确认/付款/收货）
     * </pre>
     * 字段名一律不改（{@code buyer_id / seller_id} 是 P11 定稿的公共契约），
     * 前端展示用的角色名由 {@link #myRoleLabel} / {@link #peerRoleLabel} 下发，不自行判断。
     */
    private String productType;

    /** 商品类型中文：出售 / 求购 */
    private String productTypeLabel;

    /**
     * 我在本笔交易中的角色名（后端按类型推导）：
     * 出售 = 买家 / 卖家；求购 = 供货方 / 需求方。
     */
    private String myRoleLabel;

    /** 对方在本笔交易中的角色名（同上，取另一侧） */
    private String peerRoleLabel;

    private Long buyerId;

    private Long sellerId;

    private String buyerNickname;

    private String sellerNickname;

    /** 相对当前用户的对端ID（我是买家时为 sellerId，反之亦然） */
    private Long peerId;

    private String peerNickname;

    /** 成交价（下单时商品价快照，与商品后续改价无关） */
    private BigDecimal price;

    /** 交易状态枚举名 */
    private String status;

    /** 交易状态中文（来自 {@code TradeStatus.label}，前端不自行翻译） */
    private String statusLabel;

    /** 买家留言 */
    private String remark;

    /** 取消原因 */
    private String cancelReason;

    // ---------------- 违约与售后处理（2026-11-18 L1 新增） ----------------

    /** 取消类型枚举名：MUTUAL / BREACH（历史协商取消与未申报违约均为 MUTUAL） */
    private String cancelType;

    /** 取消类型中文（来自 {@code TradeCancelType.label}） */
    private String cancelTypeLabel;

    /** 违约方枚举名：BUYER / SELLER（仅 BREACH 时有值） */
    private String breachBy;

    /** 违约方中文（来自 {@code BreachParty.label}） */
    private String breachByLabel;

    /** 违约原因 / 申报说明（仅 BREACH 时有值） */
    private String breachReason;

    /** 当前用户此刻能否「申报违约取消」（我是买卖任一方 且 卖家已确认 = TRADING/存量 ACCEPTED） */
    private boolean canDeclareBreach;

    /**
     * 当前用户此刻能否「申请售后」（2026-11-19 新增）：我是买卖任一方 且 交易已完成（COMPLETED）
     * 且尚未申报过违约。已申报（breach_by 非空，含管理员已确认）则为 false；
     * 管理员驳回清空申报字段后恢复 true（可重新申报）。
     */
    private boolean canDeclareAfterSale;

    /** 相对当前用户的角色：initiated（我发起 = 我是买家）/ received（我收到 = 我是卖家） */
    private String role;

    /** 当前用户此刻能否「确认交易」（我是 {@code seller_id} 一侧 且 状态 = PENDING；出售=卖家，求购=需求方） */
    private boolean canAccept;

    /**
     * 当前用户此刻能否「确认收货」：我是<b>收货方</b> 且 状态 = TRADING（ACCEPTED 为存量兼容）。
     *
     * <p>收货方 = 出售场景的买家 / 求购场景的需求方（{@code seller_id}），
     * 因为求购是"需求方付钱收货、供货方交付"。2026-11-19 起不再写死 buyerId。
     */
    private boolean canComplete;

    /**
     * 2026-11-18 迭代十：canComplete 语义收紧为「已支付后的买家可确认收货」——
     * 未支付的 TRADING 交易 canComplete=false、canPay=true（先付款后收货）。
     */

    /** 当前用户此刻能否「取消交易」（我是买卖任一方 且 交易未进入终态） */
    private boolean canCancel;

    /** P13 新增：当前用户此刻能否「去评价」（我是收货方 且 交易 COMPLETED 且我尚未评过；2026-11-18 起入口仅一方，2026-11-19 起该方按商品类型推导） */
    private boolean canReview;

    /** P13 新增：我是否已评价这笔交易 */
    private boolean reviewedByMe;

    /** P13 新增：对方是否已评价这笔交易 */
    private boolean reviewedByPeer;

    /**
     * 2026-11-18 新增：这笔交易所归属的会话 id（交易由会话发起，按 商品+买卖双方 唯一定位）。
     * 前端用它提供「进入沟通」入口（跳 {@code /conversations/{id}}）；可能为空（会话被删）。
     */
    private Long conversationId;

    // ---------------- 2026-11-18 迭代十：模拟支付 ----------------

    /** 支付状态：UNPAID / PAID / REFUNDED（与交易状态机正交） */
    private String payStatus;

    /** 支付状态中文标签 */
    private String payStatusLabel;

    /** 支付方式：WECHAT / ALIPAY / CAMPUS_CARD（未支付为 null） */
    private String payMethod;

    /** 模拟支付单号（未支付为 null） */
    private String payNo;

    /** 支付时间（未支付为 null） */
    private LocalDateTime payTime;

    /** 当前用户此刻能否「模拟支付」：我是付款方 且 TRADING/ACCEPTED 且未支付（求购交易付款方 = 需求方） */
    private boolean canPay;

    private LocalDateTime createTime;

    private LocalDateTime acceptTime;

    private LocalDateTime completeTime;

    private LocalDateTime cancelTime;
}
