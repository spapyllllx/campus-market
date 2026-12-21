package com.campus.market.dto;

import lombok.Data;

import java.util.ArrayList;
import java.util.List;

/**
 * 求购推荐 VO（2026-11-20 迭代十五，接口契约 §8.2.1）。
 *
 * <p>一条 {@code WANT} 求购帖 + 它在商品广场能对上的在售 {@code SALE} 商品，分两档：
 * <ol>
 *   <li>{@code matched}：<b>关键词命中</b> —— 候选的标题/描述含求购帖标题的关键词
 *       （整题短语或字母数字型号串，见实现层 {@code extractKeywords}）。
 *       这是"你求购的东西广场已经有了"的主证据，前端优先展示；</li>
 *   <li>{@code similar}：<b>同分类补充</b> —— 同分类、非本人、在售但未命中关键词的商品，
 *       让推荐页不因标题写法差异而开天窗。前端作次要展示并明确标注"同分类"。</li>
 * </ol>
 *
 * <p>匹配范围硬约束（实现层强制，前端不可绕过）：候选必须 {@code SALE + ON_SALE + 非本人发布}
 * —— 求购帖不能和自己成交，未审核/已下架商品绝不进推荐。
 */
@Data
public class WantRecommendVO {

    /** 我的求购帖（在售中，ON_SALE） */
    private ProductVO want;

    /** 关键词命中的在售出售帖（最多 10 条，新发布在前） */
    private List<ProductVO> matched = new ArrayList<>();

    /** 同分类补充的在售出售帖（未命中关键词，最多 4 条，新发布在前） */
    private List<ProductVO> similar = new ArrayList<>();

    /** 两档合计条数（前端徽标用，避免前端再算一遍） */
    private int matchCount;
}
