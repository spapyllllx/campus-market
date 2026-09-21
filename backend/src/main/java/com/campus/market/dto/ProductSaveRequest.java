package com.campus.market.dto;

import com.campus.market.enums.ProductCondition;
import com.campus.market.enums.TradeMethod;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import jakarta.validation.constraints.NotBlank;
import lombok.Data;

import java.math.BigDecimal;
import java.util.List;

/**
 * 商品创建 / 修改入参 —— P4 版（发布、图片、编辑共用）。
 *
 * <p>P4 变化：
 * <ul>
 *   <li><b>图片</b>：新增 {@link #images} 相册 URL 列表（先经 {@code POST /products/images} 上传拿到 URL）；
 *       {@link #coverImage} 由"P3 占位字段"升级为真实主图；</li>
 *   <li><b>审核</b>：发布即进入 {@code PENDING_REVIEW} 待审核（不再是 P3 的 DRAFT 草稿），
 *       编辑一律重新进入待审核（防止"先过审、后偷改内容"）；</li>
 *   <li><b>分类</b>：categoryId 必填，且必须是存在且启用的分类。</li>
 * </ul>
 *
 * <p><b>{@link #images} 的空值语义（重要）</b>：
 * <pre>
 *   null      → 不动相册（仅改其它字段；前端不传 images 时走这条）
 *   []        → 清空相册
 *   [url,...] → 全量替换为这组图片（顺序即 sortOrder）
 * </pre>
 * 之所以用"全量替换"而不是增量增删接口，是因为商品编辑本身就是一个整表单提交，
 * 全量语义不会出现"前端以为删了、后端还留着"的不一致。
 */
@Data
public class ProductSaveRequest {

    @NotNull(message = "商品分类不能为空")
    private Long categoryId;

    @NotBlank(message = "商品名称不能为空")
    @Size(max = 100, message = "商品名称不能超过 100 个字符")
    private String title;

    @Size(max = 2000, message = "商品描述不能超过 2000 个字符")
    private String description;

    @NotNull(message = "商品价格不能为空")
    @DecimalMin(value = "0.00", message = "价格不能为负数")
    @Digits(integer = 8, fraction = 2, message = "价格最多 8 位整数、2 位小数")
    private BigDecimal price;

    /** 原价，可空。填写时同样不允许负数 */
    @DecimalMin(value = "0.00", message = "原价不能为负数")
    @Digits(integer = 8, fraction = 2, message = "原价最多 8 位整数、2 位小数")
    private BigDecimal originalPrice;

    @NotNull(message = "商品成色不能为空")
    private ProductCondition conditionLevel;

    @NotNull(message = "交易方式不能为空")
    private TradeMethod tradeMethod;

    /** 面交时的交易地点，可空 */
    @Size(max = 100, message = "交易地点不能超过 100 个字符")
    private String tradeLocation;

    /** 主图 URL。留空且相册非空时，自动取相册第一张作为主图 */
    @Size(max = 255, message = "主图地址不能超过 255 个字符")
    private String coverImage;

    /**
     * 相册图片 URL 列表（先上传拿到 URL，再随表单提交）。
     * null=不改动；[]=清空；否则全量替换。
     */
    @Size(max = 9, message = "最多上传 9 张图片")
    private List<@Size(max = 255, message = "图片地址不能超过 255 个字符") String> images;
}
