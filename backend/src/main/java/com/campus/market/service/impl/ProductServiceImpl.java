package com.campus.market.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.campus.market.common.BusinessException;
import com.campus.market.common.PageQuery;
import com.campus.market.common.PageResult;
import com.campus.market.common.ResultCode;
import com.campus.market.config.UploadProperties;
import com.campus.market.dto.ProductImageVO;
import com.campus.market.dto.ProductQuery;
import com.campus.market.dto.ProductSaveRequest;
import com.campus.market.dto.ProductStatusUpdateRequest;
import com.campus.market.dto.ProductVO;
import com.campus.market.dto.WantRecommendVO;
import com.campus.market.entity.Category;
import com.campus.market.entity.Favorite;
import com.campus.market.entity.Product;
import com.campus.market.entity.ProductImage;
import com.campus.market.entity.User;
import com.campus.market.entity.UserCredit;
import com.campus.market.enums.CategoryStatus;
import com.campus.market.enums.ProductSort;
import com.campus.market.enums.ProductStatus;
import com.campus.market.enums.ProductType;
import com.campus.market.mapper.CategoryMapper;
import com.campus.market.mapper.FavoriteMapper;
import com.campus.market.mapper.ProductImageMapper;
import com.campus.market.mapper.ProductMapper;
import com.campus.market.mapper.UserCreditMapper;
import com.campus.market.mapper.UserMapper;
import com.campus.market.security.LoginUser;
import com.campus.market.security.SecurityUtils;
import com.campus.market.service.ImageStorageService;
import com.campus.market.service.ProductAuditService;
import com.campus.market.service.ProductService;
import com.campus.market.service.TradeService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;
import org.springframework.web.multipart.MultipartFile;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * 商品服务实现 —— P4（发布 / 图片 / 编辑 / 删除 / 下架 / 我的商品）+ P5（公开市场浏览）
 * + P7（发布 / 编辑 / 重新申请上架三处触发<b>同步审核</b>）。
 *
 * <p>权限与一致性落点（总指令第二十五、二十七、四十三条）：
 * <ul>
 *   <li><b>写操作与"我的商品"</b>：归属校验一律 {@link SecurityUtils#requireOwner} ——
 *       管理员天然放行，本人之外一律 403；</li>
 *   <li><b>公开浏览（P5）</b>：可见性只认 {@link ProductStatus#isPubliclyVisible()}，
 *       由本类的 {@link #listPublic} 与 {@link #getDetail} 强制，<b>不接受入参覆盖</b>；</li>
 *   <li><b>发布即 {@code PENDING_REVIEW} 并在同一事务内跑一次同步审核</b>（P7）：
 *       审核链路把 {@code PENDING_REVIEW} 推到终态（{@code ON_SALE / REJECTED / MANUAL_REVIEW}），
 *       所以"发布"返回的状态是<b>审核后的终态</b>而不是"待审核"。未通过审核的商品不进公开市场；</li>
 *   <li><b>编辑一律重新进入 {@code PENDING_REVIEW} 并重跑审核</b>（P4 定"重审"、P7 接手落地）
 *       —— 防"过审后偷改内容"；</li>
 *   <li><b>重新申请上架（{@code OFF_SHELF → PENDING_REVIEW}）同样重跑审核</b>（P7）：
 *       这条分支在 P4 的注释里就写着"必须由审核链路驱动"；</li>
 *   <li>删除：在售须先下架，交易中/已售出锁死；</li>
 *   <li>分类校验：发布 / 改分类时，分类必须存在且启用；已停用分类里的存量商品
 *       编辑其他字段时不受影响（只有"换到该分类"或"新建商品选该分类"才被拦）。</li>
 * </ul>
 *
 * <p><b>审核链路为什么不写在本类</b>（总指令第二十九条 + 架构 §七）：
 * 本类只负责"提交送审"这一动作，具体打分、结论映射、{@code product_audit} 留痕
 * 全部委托给 {@link ProductAuditService}。这样才能保证"能把商品置成 {@code ON_SALE} 的
 * 自动化入口"<b>全系统只有一处</b>（总指令第四十三条）。
 *
 * <p><b>关于"清空字段"的实现细节（P4 踩坑，务必保留）</b>：
 * {@code updateById(entity)} 的默认字段策略是 {@code NOT_NULL} —— <b>实体里的 null 不会写进 SQL</b>。
 * 因此"把描述清空""把主图去掉""清空拒绝原因"这三类操作若走 updateById 会静默失效
 * （接口返回 200，刷新后旧值还在）。本类对编辑统一改用
 * {@link com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper#set(Object, Object)}
 * （MyBatis-Plus 官方指定的"置 null"手段），显式写入每一个可空字段。
 *
 * <p><b>关于"详情"的三条出口（P5 整理，避免浏览量被内部调用污染）</b>：
 * {@link #getDetail} 是<b>对外</b>入口（做可见性校验 + 计浏览量）；
 * {@link #reloadDetail} 是<b>内部</b>入口（写操作成功后回读，不校验、不计数）。
 * 若内部也调 getDetail，一旦商品恰好是"公开 + 访问者非本人"的组合就会把浏览量算错。
 * P7 的审核结束后也必须走 {@code reloadDetail} —— <b>不能</b>用"审核一下"把浏览量刷高。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ProductServiceImpl implements ProductService {

    private final ProductMapper productMapper;
    private final ProductImageMapper productImageMapper;
    private final CategoryMapper categoryMapper;
    private final UserMapper userMapper;
    private final UserCreditMapper userCreditMapper;
    private final FavoriteMapper favoriteMapper;
    private final ImageStorageService imageStorageService;
    private final UploadProperties uploadProperties;
    /**
     * 审核编排服务（P7）。<b>注意依赖方向</b>：{@code ProductService → ProductAuditService}，
     * 而 {@code ProductAuditService} <b>不</b>反向依赖 {@code ProductService}（否则成环）——
     * 回读详情由本类在审核返回后自己走 {@link #reloadDetail}。
     */
    private final ProductAuditService productAuditService;
    /** 2026-11-18 起 TRADING 不再公开：参与方豁免裁决唯一落在 TradeService（避免口径分叉） */
    private final TradeService tradeService;

    /** MySQL 的 LIKE 默认转义字符就是反斜杠，因此只需把用户输入里的通配符转义掉即可（见 #escapeLike） */
    private static final String LIKE_ESCAPE_CHARS = "\\%_";

    // ------------------------------------------------------------------ 写操作

    @Override
    @Transactional
    public ProductVO create(ProductSaveRequest request) {
        Category category = requireUsableCategory(request.getCategoryId());

        List<String> images = normalizeImages(request.getImages());

        Product product = new Product();
        applyRequest(product, request);
        product.setUserId(SecurityUtils.getCurrentUserId());
        // 2026-11-19 求购/需求广场：类型只在此处确定（编辑不允许改类型，见 update）。
        // 不传 type 时按 SALE 处理 —— 老前端的发布请求语义完全不变。
        product.setProductType(ProductType.defaultIfNull(request.getType()));
        product.setCoverImage(resolveCover(request.getCoverImage(), images, null));
        // P4 明确行为：发布即待审核。审核流转（→ AI 审核 → 通过/拒绝/人工复核 → 在售）在 P7/P8 实装
        product.setStatus(ProductStatus.PENDING_REVIEW);
        product.setViewCount(0);
        product.setFavoriteCount(0);

        productMapper.insert(product);
        // 相册必须在商品拿到自增 id 之后才能落库（product_image 依赖 fk_pimage_product）
        saveAlbum(product.getId(), images);

        log.info("[product] 用户 {} 发布商品 id={} title={} category={} 状态=待审核 图片={}张",
                product.getUserId(), product.getId(), product.getTitle(), category.getName(), sizeOf(images));

        // P7：发布即同步审核（P7 开工指令 §五 参数 B）—— 审核链路在**同一事务内**
        // 把 PENDING_REVIEW 推到终态（ON_SALE / REJECTED / MANUAL_REVIEW），跑完即返回最终状态。
        // 之所以必须回读（reloadDetail）而不是拿手里的 product 组 VO：
        // 上面那个 product 对象的 status 还是 PENDING_REVIEW，用它组 VO 会把审核结果吞掉。
        productAuditService.audit(product.getId());

        return reloadDetail(product.getId());
    }

    @Override
    @Transactional
    public ProductVO update(Long id, ProductSaveRequest request) {
        Product product = requireOwnedProduct(id);
        requireEditableStatus(product);

        // 2026-11-19 求购/需求广场：类型不可改。
        // 出售帖与求购帖的交易角色语义相反（buyer 一侧是买家还是供货方），
        // 中途改类型会让已产生的会话 / 交易记录里的角色解释全部错位，历史无法追溯。
        if (request.getType() != null && request.getType() != ProductType.defaultIfNull(product.getProductType())) {
            throw new BusinessException(ResultCode.CONFLICT,
                    "不支持修改发布类型（出售/求购）；如需改变请下架后重新发布");
        }

        Category category = requireUsableCategory(request.getCategoryId());

        List<String> images = normalizeImages(request.getImages());
        String cover = resolveCover(request.getCoverImage(), images, product.getCoverImage());

        ProductStatus before = product.getStatus();

        // 显式 set 到 LambdaUpdateWrapper：null 字段（描述/原价/交易地点/主图/拒绝原因）才能真正清空。
        // 若这里改用 updateById(product)，以上字段的"清空"会被静默忽略。
        productMapper.update(null, new LambdaUpdateWrapper<Product>()
                .eq(Product::getId, id)
                .set(Product::getCategoryId, request.getCategoryId())
                .set(Product::getTitle, request.getTitle())
                .set(Product::getDescription, request.getDescription())
                .set(Product::getPrice, request.getPrice())
                .set(Product::getOriginalPrice, request.getOriginalPrice())
                .set(Product::getConditionLevel, request.getConditionLevel())
                .set(Product::getTradeMethod, request.getTradeMethod())
                .set(Product::getTradeLocation, request.getTradeLocation())
                .set(Product::getCoverImage, cover)
                // P4 重审规则：编辑后重新进入待审核，并清空历史拒绝原因
                .set(Product::getStatus, ProductStatus.PENDING_REVIEW)
                .set(Product::getRejectReason, null));

        if (images != null) {
            saveAlbum(id, images);
        }

        log.info("[product] 用户 {} 编辑商品 id={} 状态 {} -> 待审核（重新审核）图片={}",
                SecurityUtils.getCurrentUserId(), id, before, images == null ? "未改动" : sizeOf(images) + "张");

        // P7：编辑即重审 —— 上面已把状态落回 PENDING_REVIEW 并清空历史拒绝原因，
        // 这里紧接着跑一次同步审核（同一事务），让它直接落终态，否则商品会卡在待审核。
        productAuditService.audit(id);

        // 重新查一次：update 走的是 wrapper 而非实体，实体上的 updateTime 不会由元对象处理器回填，
        // 以库中真实值为准再组 VO，避免前端拿到过期的更新时间。
        // 这里必须走 reloadDetail 而不是 getDetail：后者会做可见性校验并计浏览量，
        // 而写操作后的回读既不该再校验权限（前面已校验过），也不该被当成一次"浏览"。
        return reloadDetail(id);
    }

    @Override
    @Transactional
    public ProductVO changeStatus(Long id, ProductStatusUpdateRequest request) {
        Product product = requireOwnedProduct(id);
        ProductStatus current = product.getStatus();
        ProductStatus target = request.getStatus();

        // P4 只开放卖家可自主完成的两条流转；其余（尤其 PENDING_REVIEW → ON_SALE）必须由审核链路驱动，
        // 否则等于绕过整套审核机制（总指令第四十三条）。
        boolean allowed = (current == ProductStatus.ON_SALE && target == ProductStatus.OFF_SHELF)
                || (current == ProductStatus.OFF_SHELF && target == ProductStatus.PENDING_REVIEW);
        if (!allowed) {
            throw new BusinessException(ResultCode.PARAM_ERROR,
                    "不支持的状态变更：「" + current.getLabel() + "」→「" + target.getLabel() + "」");
        }

        productMapper.update(null, new LambdaUpdateWrapper<Product>()
                .eq(Product::getId, id)
                .set(Product::getStatus, target)
                // 重新申请上架时清空历史拒绝原因，避免旧理由残留在详情页
                .set(target == ProductStatus.PENDING_REVIEW, Product::getRejectReason, null));

        log.info("[product] 用户 {} 变更商品 id={} 状态 {} -> {}",
                SecurityUtils.getCurrentUserId(), id, current, target);

        // P7：重新申请上架（OFF_SHELF → PENDING_REVIEW）由审核链路接手落终态 ——
        // 这条分支在 P4 的注释里就写着"必须由审核链路驱动"，P7 正是来接手它的。
        // 下架（ON_SALE → OFF_SHELF）不触发审核：下架是卖家的自主动作，不是一次送审。
        if (target == ProductStatus.PENDING_REVIEW) {
            productAuditService.audit(id);
        }

        return reloadDetail(id);
    }

    @Override
    @Transactional
    public void delete(Long id) {
        Product product = requireOwnedProduct(id);
        requireDeletableStatus(product);

        productMapper.deleteById(id);
        // 逻辑删除只把 product.deleted 置 1，**不会**触发 product_image / favorite 的
        // ON DELETE CASCADE（那两条约束只在物理删除时生效）。不显式清理就会留下孤儿行。
        productImageMapper.delete(new LambdaQueryWrapper<ProductImage>()
                .eq(ProductImage::getProductId, id));
        // P6：商品被卖家删除后，其收藏行必须一起清掉 ——
        // 否则「我的收藏」里会出现指向已删商品的条目：卡片标题、图片全空，
        // 点进去还只会拿到 410，用户完全不知道发生了什么。
        int removedFavorites = favoriteMapper.delete(new LambdaQueryWrapper<Favorite>()
                .eq(Favorite::getProductId, id));

        log.info("[product] 用户 {} 删除商品 id={} title={}（逻辑删除，相册已清理，关联收藏 {} 条已清理）",
                SecurityUtils.getCurrentUserId(), id, product.getTitle(), removedFavorites);
    }

    @Override
    @Transactional
    public ProductVO addImage(Long id, MultipartFile file) {
        Product product = requireOwnedProduct(id);
        requireEditableStatus(product);

        long count = productImageMapper.selectCount(new LambdaQueryWrapper<ProductImage>()
                .eq(ProductImage::getProductId, id));
        if (count >= uploadProperties.getMaxImagesPerProduct()) {
            throw new BusinessException(ResultCode.CONFLICT,
                    "单个商品最多上传 " + uploadProperties.getMaxImagesPerProduct() + " 张图片");
        }

        String url = imageStorageService.storeProductImage(file);

        ProductImage image = new ProductImage();
        image.setProductId(id);
        image.setImageUrl(url);
        image.setSortOrder((int) count);   // 追加到末尾

        productImageMapper.insert(image);

        // 商品还没有主图时，新上传的这张自动成为主图（列表页展示需要）
        if (product.getCoverImage() == null || product.getCoverImage().isBlank()) {
            productMapper.update(null, new LambdaUpdateWrapper<Product>()
                    .eq(Product::getId, id)
                    .set(Product::getCoverImage, url));
        }

        log.info("[product] 用户 {} 为商品 id={} 追加图片，当前共 {} 张",
                SecurityUtils.getCurrentUserId(), id, count + 1);
        return reloadDetail(id);
    }

    // ------------------------------------------------------------------ 公开市场（P5）

    /**
     * 公开商品列表 —— 任务书点名的风险点（"公开列表误把未审核商品查出来"）就在这里。
     *
     * <p>防护思路不是"记得加 status 条件"，而是把"允许公开的状态集合"先算出来，
     * <b>无条件</b>拼进 where（见 {@link #resolvePublicStatuses}）：
     * 即使将来有人往 Controller 加了新参数，也绕不过这一步。
     *
     * <p>查询条件之间还藏着一个经典的括号陷阱：关键词要写成
     * {@code AND (title LIKE ? OR description LIKE ?)}，如果把 {@code or()}
     * 平铺在 {@code status IN (...)} 旁边，SQL 会变成
     * {@code status IN (...) AND title LIKE ? OR description LIKE ?}，
     * 于是<b>任何描述命中关键词的待审核商品都会被查出来</b>。
     * 本方法用 {@code and(consumer)} 把 OR 组包成一个整体条件。
     *
     * <p><b>2026-11-19 求购广场</b>：最外层再恒加一条 {@code product_type = ?}（缺省 SALE）。
     * 类型被放在"可见性"之前而不是做成可选的 if —— 它和可见性一样是<b>列表口径</b>，
     * 不是"用户可选的细化筛选"，不能被入参绕过（求购 tab 与出售 tab 必须天然互斥）。
     */
    @Override
    public PageResult<ProductVO> listPublic(ProductQuery query) {
        validatePriceRange(query);

        List<ProductStatus> statuses = resolvePublicStatuses(query.getStatus());
        String keyword = StringUtils.hasText(query.getKeyword())
                ? escapeLike(query.getKeyword().trim())
                : null;
        List<Long> categoryIds = query.getCategoryId() == null
                ? null
                : loadCategoryIdsWithChildren(query.getCategoryId());

        LambdaQueryWrapper<Product> wrapper = new LambdaQueryWrapper<Product>()
                // ① 类型：出售 / 求购两个 tab 各查各的（缺省 SALE，求购帖必须显式传 WANT 才会出现）
                //    这条是 2026-11-19 新增的"互不串"保证：出售列表里永远不会有求购帖，反之亦然
                .eq(Product::getProductType, ProductType.defaultIfNull(query.getType()))
                // ② 可见性：公开商品池。与"谁在查"无关，也不接受入参覆盖
                .in(Product::getStatus, statuses)
                // ③ 关键词：名称或描述命中（用 and(...) 整体包住，避免上面的括号陷阱）
                .and(keyword != null,
                        w -> w.like(Product::getTitle, keyword).or().like(Product::getDescription, keyword))
                // ④ 分类：一级分类连带其子分类
                .in(categoryIds != null, Product::getCategoryId, categoryIds == null ? List.of() : categoryIds)
                // ⑤ 价格区间（含端点）；求购场景下这是"预算区间"，语义由前端文案区分，过滤逻辑一致
                .ge(query.getMinPrice() != null, Product::getPrice, query.getMinPrice())
                .le(query.getMaxPrice() != null, Product::getPrice, query.getMaxPrice());

        applySort(wrapper, query.getSort());

        Page<Product> page = productMapper.selectPage(
                new Page<>(query.getPageNum(), query.getPageSize()), wrapper);

        Map<Long, String> categoryNames = loadCategoryNames(
                page.getRecords().stream().map(Product::getCategoryId).toList());

        // 列表不联查相册与用户表（避免 N+1）：卡片只需要 coverImage 与分类名
        return PageResult.of(page, product -> {
            ProductVO vo = ProductVO.from(product);
            vo.setCategoryName(categoryNames.get(product.getCategoryId()));
            return vo;
        });
    }

    // ------------------------------------------------------------------ 求购推荐（迭代十五）

    /** 关键词上限：防止求购帖标题过碎时把 OR 链拼到失控（MySQL 也有 OR 数量成本） */
    private static final int WANT_KEYWORD_LIMIT = 5;

    /** 字母数字连续串（≥2 位）：型号 / 版本号是求购匹配里最可靠的锚点，如 iPhone15、RTX3060、第七版 */
    private static final Pattern ALNUM_RUN = Pattern.compile("[A-Za-z0-9]{2,}");

    /** 求购帖"整题短语"参与匹配的长度下限：过短的整题没有区分度 */
    private static final int WANT_PHRASE_MIN_LEN = 2;

    private static final int WANT_MATCHED_LIMIT = 10;
    private static final int WANT_SIMILAR_LIMIT = 4;
    private static final int WANT_POST_LIMIT = 20;

    @Override
    public List<WantRecommendVO> wantRecommendations() {
        Long userId = SecurityUtils.getCurrentUserId();

        // ① 我的、在售中的求购帖。审核未过 / 已下架 / 已成交的不推荐
        //    （求购帖成交后的状态收口是已知遗留，这里按"只在 ON_SALE 推"兜住语义）。
        List<Product> wants = productMapper.selectList(new LambdaQueryWrapper<Product>()
                .eq(Product::getUserId, userId)
                .eq(Product::getProductType, ProductType.WANT)
                .eq(Product::getStatus, ProductStatus.ON_SALE)
                .orderByDesc(Product::getCreateTime)
                .orderByDesc(Product::getId)
                .last("LIMIT " + WANT_POST_LIMIT));
        if (wants.isEmpty()) {
            return List.of();
        }

        // ② 分类名一次批量取（既给 VO 回填，也作为关键词补充：求购帖常写"求购一台笔记本"，
        //    分类名"笔记本电脑"反而是广场标题里最常出现的词）
        Map<Long, String> wantCatNames = loadCategoryNames(
                wants.stream().map(Product::getCategoryId).toList());

        List<WantRecommendVO> result = new ArrayList<>(wants.size());
        for (Product want : wants) {
            WantRecommendVO vo = new WantRecommendVO();
            ProductVO wantVO = ProductVO.from(want);
            wantVO.setCategoryName(wantCatNames.get(want.getCategoryId()));
            vo.setWant(wantVO);

            List<String> keywords = extractWantKeywords(want.getTitle(),
                    wantCatNames.get(want.getCategoryId()));

            // ③ 主证据：同分类 + 关键词命中（标题或描述）。候选硬约束 SALE + ON_SALE + 非本人。
            List<Product> matched = List.of();
            if (!keywords.isEmpty()) {
                matched = productMapper.selectList(new LambdaQueryWrapper<Product>()
                        .eq(Product::getProductType, ProductType.SALE)
                        .eq(Product::getStatus, ProductStatus.ON_SALE)
                        .eq(Product::getCategoryId, want.getCategoryId())
                        .ne(Product::getUserId, userId)
                        .and(w -> {
                            for (int i = 0; i < keywords.size(); i++) {
                                String kw = keywords.get(i);
                                if (i > 0) {
                                    w.or();
                                }
                                w.like(Product::getTitle, kw).or().like(Product::getDescription, kw);
                            }
                        })
                        .orderByDesc(Product::getCreateTime)
                        .orderByDesc(Product::getId)
                        .last("LIMIT " + WANT_MATCHED_LIMIT));
            }

            // ④ 补充：同分类在售（排除已命中的），标题写法不同也能让推荐页有内容可看
            Set<Long> matchedIds = matched.stream().map(Product::getId).collect(Collectors.toSet());
            List<Product> similar = productMapper.selectList(new LambdaQueryWrapper<Product>()
                    .eq(Product::getProductType, ProductType.SALE)
                    .eq(Product::getStatus, ProductStatus.ON_SALE)
                    .eq(Product::getCategoryId, want.getCategoryId())
                    .ne(Product::getUserId, userId)
                    .notIn(!matchedIds.isEmpty(), Product::getId, matchedIds)
                    .orderByDesc(Product::getCreateTime)
                    .orderByDesc(Product::getId)
                    .last("LIMIT " + WANT_SIMILAR_LIMIT));

            // ⑤ 分类名一次批量回填（matched + similar 合并取，避免逐条 N+1）
            Set<Long> candIds = new HashSet<>(matchedIds);
            similar.forEach(p -> candIds.add(p.getId()));
            Map<Long, String> candCatNames = loadCategoryNames(new ArrayList<>(candIds));
            vo.setMatched(matched.stream().map(p -> {
                ProductVO m = ProductVO.from(p);
                m.setCategoryName(candCatNames.get(p.getCategoryId()));
                return m;
            }).collect(Collectors.toList()));
            vo.setSimilar(similar.stream().map(p -> {
                ProductVO s = ProductVO.from(p);
                s.setCategoryName(candCatNames.get(p.getCategoryId()));
                return s;
            }).collect(Collectors.toList()));
            vo.setMatchCount(vo.getMatched().size() + vo.getSimilar().size());
            result.add(vo);
        }
        return result;
    }

    /**
     * 从求购帖标题提取匹配关键词（按可靠性排序，截断到 {@link #WANT_KEYWORD_LIMIT} 个）：
     * <ol>
     *   <li>字母数字连续串（≥2 位）—— 型号/版本号，如 "iPhone15"、"RTX3060"，最可靠；</li>
     *   <li>分类名（≥2 字）—— 求购帖常写口语化标题，分类名反而是广场标题里最常出现的词；</li>
     *   <li>整题短语（2~30 字）—— 卖家照抄相近措辞时命中。</li>
     * </ol>
     * 中文没有分词器（不过度开发，不上 ES / IK），整题 LIKE 是明知的天花板：
     * 命中不了时由 similar 档的同分类补充兜底，推荐页不会开天窗。
     */
    private List<String> extractWantKeywords(String title, String categoryName) {
        Set<String> tokens = new LinkedHashSet<>();
        String trimmed = title == null ? "" : title.trim();
        Matcher m = ALNUM_RUN.matcher(trimmed);
        while (m.find() && tokens.size() < WANT_KEYWORD_LIMIT) {
            tokens.add(escapeLike(m.group()));
        }
        if (categoryName != null && categoryName.length() >= WANT_PHRASE_MIN_LEN
                && tokens.size() < WANT_KEYWORD_LIMIT) {
            tokens.add(escapeLike(categoryName));
        }
        if (trimmed.length() >= WANT_PHRASE_MIN_LEN && trimmed.length() <= 30
                && tokens.size() < WANT_KEYWORD_LIMIT) {
            tokens.add(escapeLike(trimmed));
        }
        return new ArrayList<>(tokens);
    }

    /**
     * 解析公开列表实际要查的状态集合。
     *
     * <p>不传 → 全部公开状态（只剩「在售」；2026-11-18 起「交易中」不再公开，仅买卖双方可见）；
     * 传了 → 必须本身是公开状态，否则 400。
     *
     * <p><b>绝不接受 PENDING_REVIEW / REJECTED / MANUAL_REVIEW 等</b>：
     * 那等于让调用方自己决定"什么算公开"，把可见性规则交给了前端
     * （总指令第二十五条：权限与可见性不能依赖前端）。
     */
    private List<ProductStatus> resolvePublicStatuses(ProductStatus requested) {
        if (requested == null) {
            return Arrays.stream(ProductStatus.values())
                    .filter(ProductStatus::isPubliclyVisible)
                    .toList();
        }
        if (!requested.isPubliclyVisible()) {
            throw new BusinessException(ResultCode.PARAM_ERROR,
                    "公开商品列表只能筛选「在售」（交易中商品仅买卖双方可见），不支持：" + requested.getLabel());
        }
        return List.of(requested);
    }

    /**
     * 分类筛选的 id 集合：传入分类本身 + 它的直接子分类（本项目分类严格两级）。
     *
     * <p>必须带上子分类：商品基本都挂在二级分类下（发布页的级联选择器落到叶子），
     * 而用户在广场上点的往往是一级分类。不带子分类的话，点「图书教材」必然是空列表，
     * 用户会以为是平台没商品，而不是"我筛错了"。
     */
    private List<Long> loadCategoryIdsWithChildren(Long categoryId) {
        List<Long> ids = new ArrayList<>();
        ids.add(categoryId);
        categoryMapper.selectList(new LambdaQueryWrapper<Category>()
                        .select(Category::getId)
                        .eq(Category::getParentId, categoryId))
                .forEach(child -> ids.add(child.getId()));
        return ids;
    }

    /** 价格区间入参校验：负价无意义；最低价高于最高价时列表必为空，不如直接告诉调用方 */
    private void validatePriceRange(ProductQuery query) {
        BigDecimal min = query.getMinPrice();
        BigDecimal max = query.getMaxPrice();
        if (min != null && min.signum() < 0) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "最低价不能为负数");
        }
        if (max != null && max.signum() < 0) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "最高价不能为负数");
        }
        if (min != null && max != null && min.compareTo(max) > 0) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "价格区间不合法：最低价不能高于最高价");
        }
    }

    /**
     * 排序拼接。
     *
     * <p><b>每种排序都以 {@code id} 倒序兜底</b>：主排序键相同时（一堆同为 88.00 的商品），
     * 没有兜底键的排序在 MySQL 里是不稳定的，翻页时同一件商品可能出现两次、另一件却看不到 ——
     * 这是"分页 + 非唯一排序键"的经典缺陷，加一个唯一列兜底即可根除。
     */
    private void applySort(LambdaQueryWrapper<Product> wrapper, ProductSort sort) {
        ProductSort effective = sort == null ? ProductSort.LATEST : sort;
        switch (effective) {
            // 「最新」用 create_time：本项目"发布即创建"，两者同义。
            // product.publish_time 是"进入公开市场的时间"，要到 P7 审核通过才写入，
            // 现在恒为 null，用它排序会把所有商品排成随机顺序。
            case LATEST -> wrapper.orderByDesc(Product::getCreateTime);
            case PRICE_ASC -> wrapper.orderByAsc(Product::getPrice);
            case PRICE_DESC -> wrapper.orderByDesc(Product::getPrice);
            case VIEWS -> wrapper.orderByDesc(Product::getViewCount);
        }
        wrapper.orderByDesc(Product::getId);
    }

    /**
     * 转义 LIKE 通配符。
     *
     * <p>不转义的话，搜一个 {@code %} 会把整个商品库都匹配出来 —— 用户看到的现象是
     * "搜索结果莫名其妙全中了"。MySQL 的 LIKE <b>默认转义字符就是反斜杠</b>，
     * 所以把 {@code \ % _} 各加一个反斜杠即可（值走预编译参数下发，不存在注入）。
     */
    private String escapeLike(String raw) {
        StringBuilder sb = new StringBuilder(raw.length() + 8);
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            if (LIKE_ESCAPE_CHARS.indexOf(c) >= 0) {
                sb.append('\\');
            }
            sb.append(c);
        }
        return sb.toString();
    }

    // ------------------------------------------------------------------ 我的商品与详情

    @Override
    public PageResult<ProductVO> listMy(PageQuery pageQuery, List<ProductStatus> statuses) {
        Long userId = SecurityUtils.getCurrentUserId();
        boolean filterByStatus = statuses != null && !statuses.isEmpty();

        LambdaQueryWrapper<Product> wrapper = new LambdaQueryWrapper<Product>()
                .eq(Product::getUserId, userId)
                // P4：支持多状态（"待审核"分组要同时覆盖 PENDING_REVIEW / AI_REVIEWING / MANUAL_REVIEW）
                .in(filterByStatus, Product::getStatus, statuses == null ? List.of() : statuses)
                .orderByDesc(Product::getUpdateTime);

        Page<Product> page = productMapper.selectPage(
                new Page<>(pageQuery.getPageNum(), pageQuery.getPageSize()), wrapper);

        Map<Long, String> categoryNames = loadCategoryNames(
                page.getRecords().stream().map(Product::getCategoryId).toList());

        // 列表不联查相册（避免 N+1）：卡片用 coverImage 即可，相册只在详情返回
        return PageResult.of(page, product -> {
            ProductVO vo = ProductVO.from(product);
            vo.setCategoryName(categoryNames.get(product.getCategoryId()));
            return vo;
        });
    }

    @Override
    public Map<ProductStatus, Long> countMyByStatus() {
        Long userId = SecurityUtils.getCurrentUserId();

        QueryWrapper<Product> wrapper = new QueryWrapper<Product>()
                .select("status", "COUNT(*) AS cnt")
                .eq("user_id", userId)
                .groupBy("status");
        List<Map<String, Object>> rows = productMapper.selectMaps(wrapper);

        // 先把所有状态铺成 0，前端标签页徽标不必处理"键不存在"
        Map<ProductStatus, Long> result = new LinkedHashMap<>();
        for (ProductStatus s : ProductStatus.values()) {
            result.put(s, 0L);
        }
        for (Map<String, Object> row : rows) {
            String statusName = null;
            Long cnt = null;
            for (Map.Entry<String, Object> entry : row.entrySet()) {
                String key = String.valueOf(entry.getKey()).toLowerCase();
                if ("status".equals(key)) {
                    statusName = entry.getValue() == null ? null : String.valueOf(entry.getValue());
                } else if (key.contains("cnt") || key.contains("count")) {
                    if (entry.getValue() instanceof Number number) {
                        cnt = number.longValue();
                    }
                }
            }
            if (statusName == null || cnt == null) {
                continue;
            }
            try {
                result.put(ProductStatus.valueOf(statusName), cnt);
            } catch (IllegalArgumentException e) {
                // 库里出现未知状态（人工改库/历史数据）：跳过该项，不让整个统计接口失败
                log.warn("[product] 统计遇到未知商品状态：{}", statusName);
            }
        }
        return result;
    }

    /**
     * 商品详情（对外入口）—— P5 起按"商品状态"决定谁能看，而不再一律要求是本人。
     *
     * <p>分支（2026-11-18 收紧 TRADING 可见性）：
     * <ol>
     *   <li>公开状态（在售）→ 任何人可看（含未登录游客）；</li>
     *   <li><b>交易中 → 仅属主、该商品进行中交易的买卖双方（或管理员）可看</b>：
     *       参与方豁免由 {@link TradeService#isParticipantOfActiveTrade} 裁决；
     *       <b>其他人（含未登录游客）一律 404</b>（2026-11-18 迭代十一，spapy 任务书：
     *       沿用"隐私 by 404"，不暴露商品存在性）。商品同样不出现在公开列表；</li>
     *   <li>其余非公开状态 → "仅本人或管理员"（{@link SecurityUtils#requireOwner}：
     *       游客 401、他人 403）。待审核 / 审核拒绝 / 已售出等都不公开；</li>
     *   <li>不存在 → 410、已逻辑删除 → 410（{@code selectById} 自带逻辑删除过滤）。</li>
     * </ol>
     *
     * <p>浏览量只在"公开商品 + 访问者不是本人也不是管理员"时 +1：
     * 卖家自己反复刷新自己的商品，或管理员在后台点开看一眼，都不该算作一次真实浏览。
     * 自增交给数据库（{@code view_count = view_count + 1}），
     * 避免"读出来 +1 再写回"在并发下互相覆盖丢计数。
     */
    @Override
    @Transactional
    public ProductVO getDetail(Long id) {
        Product product = requireExistingProduct(id);

        LoginUser viewer = SecurityUtils.getCurrentLoginUserOrNull();
        boolean isOwner = viewer != null && viewer.getUserId().equals(product.getUserId());
        boolean isAdmin = viewer != null && viewer.isAdmin();
        boolean publiclyVisible = product.getStatus().isPubliclyVisible();

        if (!publiclyVisible) {
            // 2026-11-18 迭代十一：TRADING 的可见人 = 属主 + 该笔交易的买卖双方 + 管理员（spapy 任务书第 3 条）
            boolean tradingVisible = product.getStatus() == ProductStatus.TRADING
                    && viewer != null
                    && (viewer.getUserId().equals(product.getUserId())
                        || viewer.isAdmin()
                        || tradeService.isParticipantOfActiveTrade(id, viewer.getUserId()));
            if (tradingVisible) {
                // 放行，走正常详情
            } else if (product.getStatus() == ProductStatus.TRADING) {
                // 交易中的商品对其他人（含游客）统一 404 ——
                // 隐私 by 404，不暴露"这件商品存在但正在交易"这一事实
                throw new BusinessException(ResultCode.NOT_FOUND, "商品不存在或已下架");            // 404
            } else {
                // 其余非公开商品：仅本人或管理员。未登录走到这里会抛 401，他人抛 403
                SecurityUtils.requireOwner(product.getUserId());
            }
        }

        if (publiclyVisible && !isOwner && !isAdmin) {
            productMapper.update(null, new LambdaUpdateWrapper<Product>()
                    .eq(Product::getId, id)
                    .setSql("view_count = view_count + 1"));
            product.setViewCount(product.getViewCount() == null ? 1 : product.getViewCount() + 1);
            log.debug("[product] 商品 id={} 浏览量 +1（访问者 userId={}）", id,
                    viewer == null ? "游客" : viewer.getUserId());
        }

        return assembleDetail(product);
    }

    /**
     * 写操作成功后的详情回读（内部用）：<b>不校验权限、不计浏览量</b>。
     *
     * <p>为什么必须与 {@link #getDetail} 分开：{@code update / changeStatus / addImage}
     * 结束后都要回读一份最新 VO 返给前端。如果它们也调 getDetail，
     * 那么"卖家给自己在售商品追加一张图"就会命中
     * {@code publiclyVisible && !isOwner} 之外的组合而被误计数，
     * 更糟的是将来有人把守卫条件改松一点就会静默算错。
     * 权限前面已经校验过，计数只属于"被别人看"这一件事。
     *
     * <p><b>P6 起本方法是接口方法</b>：收藏 / 取消收藏成功后同样要走这条路径回读
     * （收藏数变了要回显），而收藏动作绝不能被算成一次浏览。见 {@code ProductService#reloadDetail}。
     */
    @Override
    public ProductVO reloadDetail(Long id) {
        return assembleDetail(requireExistingProduct(id));
    }

    /** 详情装配：商品字段 + 分类名 + 卖家昵称/信誉分 + 相册 + 当前用户是否已收藏 */
    private ProductVO assembleDetail(Product product) {
        ProductVO vo = ProductVO.from(product);

        vo.setCategoryName(loadCategoryNames(List.of(product.getCategoryId())).get(product.getCategoryId()));

        User seller = userMapper.selectById(product.getUserId());
        if (seller != null) {
            vo.setSellerNickname(seller.getNickname());
        }
        // 卖家信誉分：买家判断"要不要和这个人交易"的关键依据，属于公开信息
        vo.setSellerCreditScore(loadCreditScore(product.getUserId()));

        vo.setImages(loadImages(product.getId()).stream().map(ProductImageVO::from).toList());

        // P6：当前登录用户的收藏状态。用 getCurrentUserIdOrNull —— 详情接口游客也能访问，
        // 游客拿到 false（按钮显示"收藏商品"，点下去才引导登录），而不是让这里抛 401。
        vo.setFavorited(isFavoritedByCurrentUser(product.getId()));
        return vo;
    }

    /** 当前登录用户是否收藏了该商品；游客恒 false（不查库） */
    private boolean isFavoritedByCurrentUser(Long productId) {
        Long userId = SecurityUtils.getCurrentUserIdOrNull();
        if (userId == null) {
            return false;
        }
        return favoriteMapper.selectCount(new LambdaQueryWrapper<Favorite>()
                .eq(Favorite::getUserId, userId)
                .eq(Favorite::getProductId, productId)) > 0;
    }

    /** 商品必须存在（不存在 / 已逻辑删除 → 410），与 P3/P4 的行为保持一致 */
    private Product requireExistingProduct(Long id) {
        Product product = productMapper.selectById(id);
        if (product == null) {
            throw new BusinessException(ResultCode.DATA_NOT_EXIST, "商品不存在或已被删除");
        }
        return product;
    }

    /** 卖家信誉分；无 {@code user_credit} 记录时返回 null（前端显示 "-"，不能显示 0 误导用户） */
    private Integer loadCreditScore(Long userId) {
        UserCredit credit = userCreditMapper.selectOne(new LambdaQueryWrapper<UserCredit>()
                .eq(UserCredit::getUserId, userId));
        return credit == null ? null : credit.getCreditScore();
    }

    // ------------------------------------------------------------------ 状态与权限守卫

    /** 分类必须存在且启用（发布 / 换分类场景）。存量商品挂在已停用分类下不影响其编辑其他字段 */
    private Category requireUsableCategory(Long categoryId) {
        Category category = categoryMapper.selectById(categoryId);
        if (category == null) {
            throw new BusinessException(ResultCode.DATA_NOT_EXIST, "所选分类不存在或已被删除");
        }
        if (category.getStatus() != CategoryStatus.ENABLED) {
            throw new BusinessException(ResultCode.CONFLICT, "所选分类已停用，请重新选择分类");
        }
        return category;
    }

    /** 取自己的商品（不存在 404；非本人 403 —— 管理员天然放行） */
    private Product requireOwnedProduct(Long id) {
        Product product = requireExistingProduct(id);
        SecurityUtils.requireOwner(product.getUserId());
        return product;
    }

    /** 交易中 / 已售出的商品禁止编辑（交易记录可追溯，总指令第四十三条） */
    private void requireEditableStatus(Product product) {
        if (!product.getStatus().isEditable()) {
            throw new BusinessException(ResultCode.CONFLICT,
                    "商品当前状态为「" + product.getStatus().getLabel() + "」，不允许编辑");
        }
    }

    /**
     * 删除状态守卫：在售商品必须先下架；交易中 / 已售出锁死。
     * 「先下架再删除」让商品从市场消失这件事总有一次明确的动作留痕。
     */
    private void requireDeletableStatus(Product product) {
        ProductStatus status = product.getStatus();
        if (status.isDeletable()) {
            return;
        }
        if (status == ProductStatus.ON_SALE) {
            throw new BusinessException(ResultCode.CONFLICT, "在售商品请先「下架」，再删除");
        }
        throw new BusinessException(ResultCode.CONFLICT,
                "商品当前状态为「" + status.getLabel() + "」，不允许删除");
    }

    // ------------------------------------------------------------------ 图片与视图组装

    /**
     * 归一化相册入参：
     * <ul>
     *   <li>{@code null} → 返回 null，表示"本次不改动相册"；</li>
     *   <li>去空白、去重（保序）、数量上限校验、URL 必须来自本站上传接口。</li>
     * </ul>
     */
    private List<String> normalizeImages(List<String> images) {
        if (images == null) {
            return null;
        }
        LinkedHashSet<String> cleaned = new LinkedHashSet<>();
        for (String url : images) {
            if (url == null || url.isBlank()) {
                continue;
            }
            String trimmed = url.trim();
            // 只接受本系统上传接口产出的地址：防止把任意外部 URL 塞进相册（外链、追踪、失效图片）
            if (!trimmed.startsWith(uploadProperties.getUrlPrefix() + "/")) {
                throw new BusinessException(ResultCode.PARAM_ERROR,
                        "图片地址不合法，请通过图片上传接口获取");
            }
            cleaned.add(trimmed);
        }
        if (cleaned.size() > uploadProperties.getMaxImagesPerProduct()) {
            throw new BusinessException(ResultCode.PARAM_ERROR,
                    "单个商品最多上传 " + uploadProperties.getMaxImagesPerProduct() + " 张图片");
        }
        return new ArrayList<>(cleaned);
    }

    /** 主图解析：显式 coverImage 优先 → 相册第一张 → 保留原值（相册未改动时） */
    private String resolveCover(String explicit, List<String> images, String existing) {
        if (explicit != null && !explicit.isBlank()) {
            return explicit.trim();
        }
        if (images != null) {
            return images.isEmpty() ? null : images.get(0);
        }
        return existing;
    }

    /** 全量替换相册（调用方需保证 images 非 null） */
    private void saveAlbum(Long productId, List<String> images) {
        productImageMapper.delete(new LambdaQueryWrapper<ProductImage>()
                .eq(ProductImage::getProductId, productId));
        if (images == null || images.isEmpty()) {
            return;
        }
        for (int i = 0; i < images.size(); i++) {
            ProductImage image = new ProductImage();
            image.setProductId(productId);
            image.setImageUrl(images.get(i));
            image.setSortOrder(i);
            productImageMapper.insert(image);
        }
    }

    private List<ProductImage> loadImages(Long productId) {
        return productImageMapper.selectList(new LambdaQueryWrapper<ProductImage>()
                .eq(ProductImage::getProductId, productId)
                .orderByAsc(ProductImage::getSortOrder)
                .orderByAsc(ProductImage::getId));
    }

    private int sizeOf(List<String> images) {
        return images == null ? 0 : images.size();
    }

    private void applyRequest(Product product, ProductSaveRequest request) {
        product.setCategoryId(request.getCategoryId());
        product.setTitle(request.getTitle());
        product.setDescription(request.getDescription());
        product.setPrice(request.getPrice());
        product.setOriginalPrice(request.getOriginalPrice());
        product.setConditionLevel(request.getConditionLevel());
        product.setTradeMethod(request.getTradeMethod());
        product.setTradeLocation(request.getTradeLocation());
    }

    /** 批量查分类名（一次 IN 查询，避免 N+1） */
    private Map<Long, String> loadCategoryNames(List<Long> categoryIds) {
        List<Long> ids = categoryIds.stream().filter(Objects::nonNull).distinct().toList();
        if (ids.isEmpty()) {
            return Collections.emptyMap();
        }
        return categoryMapper.selectBatchIds(ids).stream()
                .collect(Collectors.toMap(Category::getId, Category::getName, (a, b) -> a));
    }
}
