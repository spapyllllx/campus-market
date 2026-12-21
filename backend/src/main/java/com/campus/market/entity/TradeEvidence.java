package com.campus.market.entity;

import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 交易违约/售后证据补充（2026-11-20，spapy：管理后台要能看到更多证据）。
 *
 * <p>违约申报原本只有 {@code trade.breach_reason} 一段文字；本表让买卖任一方在申报后
 * 追加「证据说明 + 截图」，管理员在违约工作台直接查看作为判定参考。
 *
 * <p>设计要点：
 * <ul>
 *   <li><b>不设 {@code (trade_id, user_id)} 唯一键</b> —— 一方可以分多次补证据
 *       （先传聊天截图，再补充物流记录），防刷由服务层限制每人每交易 ≤ {@link #MAX_PER_USER_PER_TRADE} 条；</li>
 *   <li><b>不参与信誉计算</b> —— 证据只是判定参考，确认/驳回（§8.14.3 / §8.14.3.1）语义完全不受它影响；</li>
 *   <li>双方会话沟通记录<b>不存本表</b> —— 复用 message 表，管理员走
 *       {@code GET /admin/transactions/{id}/messages} 只读查看（TradeServiceImpl#adminListMessages）。</li>
 * </ul>
 */
@Data
@TableName("trade_evidence")
public class TradeEvidence {

    /** 同一人对同一交易最多可提交的证据条数（服务层防刷，不设 DB 唯一键的原因见类注释） */
    public static final int MAX_PER_USER_PER_TRADE = 5;

    /** 单条证据最多图片张数（URL 须先经 POST /products/images 上传获得，与本站图片同源可控） */
    public static final int MAX_IMAGES = 3;

    private Long id;

    /** 交易ID（FK → trade.id） */
    private Long tradeId;

    /** 提交人用户ID（必须是交易参与方，服务层校验） */
    private Long userId;

    /** 证据说明（必填，≤500 字） */
    private String content;

    /**
     * 证据图片 URL，JSON 数组字符串（如 {@code ["/api/uploads/products/20261120/x.jpg"]}）。
     * 与 Review.images 同套路：TEXT 存 JSON，不做 typeHandler 映射，序列化/解析在 DTO 层完成。
     */
    private String images;

    /** 逻辑删除：0-正常 1-已删除 */
    @TableLogic
    private Integer deleted;

    private LocalDateTime createTime;

    private LocalDateTime updateTime;
}
