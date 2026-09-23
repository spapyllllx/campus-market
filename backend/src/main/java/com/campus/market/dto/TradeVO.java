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
 *   <li><b>可操作态由后端裁决</b>：{@code canAccept / canStart / canComplete / canCancel} 由服务层按
 *       状态机 + 角色算好。前端只负责"按后端说的显示按钮"，**不自行翻译状态机**
 *       （总指令第二十八条：流转必须由后端校验当前状态后执行）。这样即使前端写错，
 *       点击仍会被服务层 403/409 拦下，不会产生非法流转。</li>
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

    /** 相对当前用户的角色：initiated（我发起 = 我是买家）/ received（我收到 = 我是卖家） */
    private String role;

    /** 当前用户此刻能否「卖家确认」（我是卖家 且 状态 = PENDING） */
    private boolean canAccept;

    /** 当前用户此刻能否「进入交易」（我是卖家 且 状态 = ACCEPTED） */
    private boolean canStart;

    /** 当前用户此刻能否「完成交易」（我是买卖任一方 且 状态 = TRADING） */
    private boolean canComplete;

    /** 当前用户此刻能否「取消交易」（我是买卖任一方 且 交易未进入终态） */
    private boolean canCancel;

    /** P13 新增：当前用户此刻能否「去评价」（交易 COMPLETED 且我尚未评过） */
    private boolean canReview;

    /** P13 新增：我是否已评价这笔交易 */
    private boolean reviewedByMe;

    /** P13 新增：对方是否已评价这笔交易 */
    private boolean reviewedByPeer;

    private LocalDateTime createTime;

    private LocalDateTime acceptTime;

    private LocalDateTime completeTime;

    private LocalDateTime cancelTime;
}
