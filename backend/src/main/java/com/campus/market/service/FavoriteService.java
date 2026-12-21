package com.campus.market.service;

import com.campus.market.common.PageQuery;
import com.campus.market.common.PageResult;
import com.campus.market.dto.ProductVO;
import com.campus.market.enums.ProductStatus;

/**
 * 收藏服务 —— P6（商品收藏与个人商品管理）。
 *
 * <p><b>可收藏范围沿用公开可见性规则</b>（{@link ProductStatus#isPubliclyVisible()}）：
 * 只有「在售」（2026-11-18 迭代十一起「交易中」不再公开，故也不能收藏）
 * 且<b>不是自己发布</b>的商品能收藏；其余一律 409。
 * 理由：待审核 / 审核拒绝 / 人工复核 / 已售出 / 已下架的商品，普通用户在公开市场里本来就看不到，
 * 若收藏接口放行，它就成了绕开可见性的旁路（总指令第二十五、四十三条）。
 * P6 的验收测试专门锁死这一条——就像 P5 锁死「公开列表不能查出未审核商品」一样。
 *
 * <p><b>幂等是本服务的核心契约</b>：
 * <ul>
 *   <li>{@link #add} 重复调用不报错、不产生第二行、不重复累加计数；</li>
 *   <li>{@link #remove} 重复调用不报错、不会把计数减成负数。</li>
 * </ul>
 * 前端"双击收藏按钮"是很常见的真实场景，接口必须能扛住，而不是把 500 抛给用户。
 *
 * <p><b>返回 {@link ProductVO} 而不是自造的收藏 VO</b>：前端点完收藏要立刻更新
 * 「收藏数 + 按钮态」，一次请求拿全即可，不必再回头刷新一次详情。
 * 且回读走 {@link ProductService#reloadDetail}（不计浏览量），
 * 否则「点一下收藏」就会把自己的浏览量刷高（P5 关键决策 4）。
 */
public interface FavoriteService {

    /**
     * 收藏商品（幂等）。仅本人，且商品必须是公开状态、非自己发布。
     *
     * @return 更新后的商品详情（含最新 {@code favoriteCount}，且 {@code favorited=true}）
     */
    ProductVO add(Long productId);

    /**
     * 取消收藏（幂等）。
     *
     * <p><b>取消收藏不要求商品仍处于公开状态</b>：商品下架 / 售出后，
     * 用户必须还能把这条收藏从自己的列表里去掉，否则「我的收藏」会积一堆删不掉的条目。
     * 但商品本身不存在（含已被卖家删除）仍然是 410。
     *
     * @return 更新后的商品详情（{@code favorited=false}）
     */
    ProductVO remove(Long productId);

    /**
     * 我的收藏（分页），按收藏时间倒序。
     *
     * <p>只返回当前登录用户的收藏，接口不接受 {@code userId} 参数 ——
     * 「看别人的收藏」这个入口在形状上就不存在。
     *
     * <p>商品后续下架 / 售出 / 退回审核时<b>条目保留不隐藏</b>
     * （用户需要知道"为什么买不到"），此时 {@code unavailableReason} 给出原因，
     * 前端渲染成置灰卡片；商品被卖家删除时其收藏行已在删除商品时同步清理。
     */
    PageResult<ProductVO> listMy(PageQuery pageQuery);
}
