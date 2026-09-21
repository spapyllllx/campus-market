package com.campus.market.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.Data;

/**
 * 分类创建 / 修改入参（管理员）。
 *
 * <p>创建与修改共用一个 DTO：修改时路径上带 id，body 结构完全一致。
 *
 * <p>唯一性校验（code 全局唯一、name 同级唯一）在 Service 层做 ——
 * 表里只有 code 有 DB 唯一索引；name 走服务层校验是 P3 的明确决策
 * （数据库零结构变化，见 docs/项目纪要.md P3 关键决策）。
 */
@Data
public class CategorySaveRequest {

    @NotBlank(message = "分类名称不能为空")
    @Size(max = 50, message = "分类名称不能超过 50 个字符")
    private String name;

    /** 英文编码，全局唯一，创建后建议不改动（前端按 code 取值） */
    @NotBlank(message = "分类编码不能为空")
    @Pattern(regexp = "^[a-z][a-z0-9_]{1,49}$", message = "分类编码必须以小写字母开头，只含小写字母、数字、下划线")
    private String code;

    /** 父分类ID，0 表示一级分类。严格两级结构：二级分类的 parentId 必须指向一级分类 */
    @NotNull(message = "父分类ID不能为空（一级分类传 0）")
    private Long parentId;

    @Size(max = 100, message = "图标不能超过 100 个字符")
    private String icon;

    /** 排序值，小的在前。不传默认 0 */
    private Integer sortOrder;

    /** ENABLED / DISABLED。创建时不传默认 ENABLED */
    private String status;
}
