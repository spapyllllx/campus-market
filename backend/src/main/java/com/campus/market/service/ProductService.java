package com.campus.market.service;

import com.campus.market.common.PageQuery;
import com.campus.market.common.PageResult;
import com.campus.market.dto.ProductQuery;
import com.campus.market.dto.ProductSaveRequest;
import com.campus.market.dto.ProductStatusUpdateRequest;
import com.campus.market.dto.ProductVO;
import com.campus.market.dto.WantRecommendVO;
import com.campus.market.enums.ProductStatus;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;
import java.util.Map;

/**
 * 商品服务 —— P4（发布 / 图片 / 编辑 / 删除 / 下架 / 我的商品）+ P5（公开市场浏览）。
 *
 * <p>P4 边界：商品发布后进入 {@link ProductStatus#PENDING_REVIEW} 待审核，<b>不直接公开</b>；
 * 真正的审核流转（待审核 → AI 审核 → 通过/拒绝/人工复核 → 在售）在 P7/P8 实装，
 * 交易约束在 P11。
 *
 * <p>P5 边界：公开市场的浏览、搜索、筛选、排序与游客可见详情；
 * 收藏在 P6、平台内沟通在 P10。
 *
 * <p>状态规则由本服务统一收口，前端不得自行决定状态（总指令第二十八条）。
 */
public interface ProductService {

    /**
     * 发布商品。
     *
     * <p>P4 行为：创建后状态为 {@code PENDING_REVIEW} 待审核 ——
     * 商品在审核通过前不会出现在公开市场（总指令第七条）。
     */
    ProductVO create(ProductSaveRequest request);

    /**
     * <b>公开商品列表</b>（商品广场 / 搜索结果）—— P5 新增，游客可访问。
     *
     * <p>与 {@link #listMy} 的本质区别：本方法返回的是<b>公开商品池</b>，
     * 固定只查 {@link ProductStatus#isPubliclyVisible()} 为 true 的状态
     * （{@code ON_SALE / TRADING}），与"谁在查"无关。
     * 调用方传进来的 {@code status} 只能在这个集合内进一步收窄，
     * 传 {@code PENDING_REVIEW} 等一律 400 —— <b>可见性规则不允许被入参绕过</b>。
     *
     * <p>这是任务书点名的风险点（"公开列表误把未审核商品查出来"）：
     * 因此实现里先算好"允许的状态集合"，再把它作为 where 条件拼接，
     * 而不是"如果传了 status 就按 status 查、没传就不加条件"。
     *
     * @param query 关键词 / 分类 / 价格区间 / 状态 / 排序 / 分页
     */
    PageResult<ProductVO> listPublic(ProductQuery query);

    /**
     * 求购推荐（2026-11-20 迭代十五，接口契约 §8.2.1）：
     * 对当前用户<b>在售中</b>（{@code ON_SALE}）的每条求购帖（{@code WANT}），
     * 在商品广场（{@code SALE + ON_SALE + 非本人发布}）里找"你要的东西已经有人出了"的匹配。
     *
     * <p>返回按求购帖创建时间倒序；匹配分两档：{@code matched}（关键词命中，主证据）与
     * {@code similar}（同分类补充）。不传分页：一个用户的求购帖通常个位数，一次拉全即可
     * （上限由实现层控制）。
     */
    List<WantRecommendVO> wantRecommendations();

    /**
     * 我的商品列表（分页），可按状态筛选。按更新时间倒序。
     *
     * @param statuses 状态筛选；{@code null} 或空表示不筛选（"全部"）。
     *                 P4 起支持<b>多个状态</b>，因为「我的商品」页的"待审核"分组
     *                 在业务上要同时涵盖 {@code PENDING_REVIEW / AI_REVIEWING / MANUAL_REVIEW}。
     *                 单个状态照传，与 P3 行为兼容。
     */
    PageResult<ProductVO> listMy(PageQuery pageQuery, List<ProductStatus> statuses);

    /**
     * 我的商品按状态分组计数 —— 供「我的商品」页的状态标签页徽标使用。
     * 返回<b>全量状态键</b>（无记录的状态为 0），前端无需处理缺失键。
     */
    Map<ProductStatus, Long> countMyByStatus();

    /**
     * 商品详情。
     *
     * <p><b>P5 起可见性规则（取代 P3/P4 的"仅本人或管理员"）</b>：
     * <ul>
     *   <li>{@code ON_SALE}（{@link ProductStatus#isPubliclyVisible()}）：
     *       <b>任何人可见，包括未登录游客</b>——公开市场点进详情必须能看，否则浏览链路断掉；</li>
     *   <li>{@code TRADING}（2026-11-18 迭代十一收紧）：
     *       <b>仅属主、该商品进行中交易的成交买家、管理员可见</b>；
     *       其余登录用户与游客一律 <b>404</b>（隐私 by 404：不暴露"正在被别人交易"）；
     *       判断参与方走 {@code TradeService#isParticipantOfActiveTrade}，与发起会话/收藏同一口径；</li>
     *   <li>其余状态（待审核 / AI审核中 / 审核通过待上架 / 审核拒绝 / 人工复核中 / 已售出 / 已下架）：
     *       <b>仅本人与管理员可见</b>，他人 403、游客 401。
     *       已售出商品不公开，但成交双方与管理员仍可查历史；</li>
     *   <li>商品不存在 → 404；已逻辑删除 → 410。</li>
     * </ul>
     *
     * <p><b>浏览量统计</b>：仅当"商品是公开的"且"访问者既不是卖家本人也不是管理员"时
     * {@code view_count} 原子自增 1（卖家自己反复刷新、管理员审核查看都不该抬高浏览量）。
     * 返回的 VO 里带的是<b>自增后</b>的值。
     */
    ProductVO getDetail(Long id);

    /**
     * 编辑商品。仅本人（管理员经 {@code requireOwner} 天然放行）；
     * 交易中 / 已售出的商品不允许编辑。
     *
     * <p><b>P4 重审规则</b>：编辑成功后商品一律重新进入 {@link ProductStatus#PENDING_REVIEW}
     * 并清空历史拒绝原因，避免"审核通过后再改内容"绕过审核。
     */
    ProductVO update(Long id, ProductSaveRequest request);

    /**
     * 变更商品状态 —— P4 只开放卖家可自主完成的两条流转：
     * <pre>
     *   ON_SALE   → OFF_SHELF       下架
     *   OFF_SHELF → PENDING_REVIEW  重新申请上架（须重新过审）
     * </pre>
     * 其余目标状态 400。不允许把审核中的商品直接改成在售（那等于绕过审核）。
     */
    ProductVO changeStatus(Long id, ProductStatusUpdateRequest request);

    /**
     * 删除商品（逻辑删除）。仅本人。
     * 在售商品须先下架；交易中 / 已售出的商品不允许删除。
     */
    void delete(Long id);

    /**
     * 上传一张图片并追加到指定商品的相册（仅本人，且商品可编辑）。
     * 商品没有主图时，新上传的这张自动成为主图。
     */
    ProductVO addImage(Long id, MultipartFile file);

    /**
     * <b>详情回读（内部写操作后的回显口径）</b>—— P4 起为私有方法，P6 提升到接口。
     *
     * <p>与 {@link #getDetail} 的分工（P5 关键决策 4）：
     * <ul>
     *   <li>{@link #getDetail} 是<b>对外</b>入口：做可见性校验，并对"公开商品 + 非本人非管理员"计浏览量；</li>
     *   <li>本方法是<b>内部</b>入口：<b>不校验权限、不计浏览量</b>，只负责"把库里最新状态装配成 VO"。</li>
     * </ul>
     *
     * <p>P6 为什么必须把它提升到接口：收藏 / 取消收藏成功后也要返回最新商品（收藏数变了），
     * 而收藏动作<b>绝不该被算成一次浏览</b>。
     * 若 P6 的收藏服务复制一份装配逻辑，就会出现"两个接口返回的详情字段不一样"的漂移；
     * 若收藏服务直接调 {@link #getDetail}，就会出现"点一下收藏浏览量 +1"的缺陷。
     * 两条路都不好，所以把这条路径显式开放出来。
     *
     * @param id 商品 id；不存在 / 已逻辑删除 → 410
     */
    ProductVO reloadDetail(Long id);
}
