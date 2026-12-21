package com.campus.market.dto;

import com.campus.market.entity.Product;
import com.campus.market.enums.ProductType;
import lombok.Data;

import java.math.BigDecimal;

/**
 * 审核器入参 —— 送给 {@code AgentAuditService} 的<b>不可变快照</b>（P7 新增）。
 *
 * <p>为什么不让审核器直接收 {@code Product} 实体：
 * <ol>
 *   <li><b>收紧权限面</b>（总指令第二十九条 + AUTH-04）：审核器能看到的字段就这几个，
 *       代码上它拿不到卖家 id、也拿不到 {@code status}，自然改不了不该它改的东西；</li>
 *   <li><b>给 P8 的真实 AI 一个明确的 prompt 载荷</b>：将来组 prompt 就用这几个字段，
 *       不用再去实体里挑字段（挑漏一项就是"必检项"漏检）。</li>
 * </ol>
 *
 * <p>字段与 §5.2「必检项」一一对应：名称 / 描述 / 分类 / 价格 / 图片 / 信息完整性。
 * <b>图片只带"有没有"，不带 URL</b>：P7 是纯代码规则引擎，不做图像分析；
 * P8 要分析图片时在实现类里按需扩展本类（并同步接口契约）。
 */
@Data
public class AuditInput {

    /** 商品名称 */
    private String title;

    /** 商品描述（可空） */
    private String description;

    /** 分类名（用于判断"名称-描述-分类是否基本匹配"） */
    private String categoryName;

    /**
     * 发布类型（2026-11-19 新增）：SALE / WANT。
     *
     * <p>审核器需要它来判断"图片是不是必填项"：出售帖没图 = 买家无从判断成色（扣分），
     * 求购帖没图属正常形态（需求帖往往只有一句"想收 XX"），不应扣分。
     * 违规词、价格异常、描述完整性等规则对两种类型完全一致。
     */
    private ProductType productType;

    /** 售价 */
    private BigDecimal price;

    /** 原价（可空） */
    private BigDecimal originalPrice;

    /** 是否至少有一张图（主图或相册） */
    private boolean hasImage;

    /** 从实体构造（{@code categoryName} 与 {@code hasImage} 由调用方查好后传入） */
    public static AuditInput of(Product product, String categoryName, boolean hasImage) {
        AuditInput input = new AuditInput();
        input.setTitle(product.getTitle());
        input.setDescription(product.getDescription());
        input.setCategoryName(categoryName);
        input.setProductType(ProductType.defaultIfNull(product.getProductType()));
        input.setPrice(product.getPrice());
        input.setOriginalPrice(product.getOriginalPrice());
        input.setHasImage(hasImage);
        return input;
    }
}
