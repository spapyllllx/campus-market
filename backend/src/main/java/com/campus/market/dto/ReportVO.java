package com.campus.market.dto;

import lombok.Data;

import java.time.LocalDateTime;

/**
 * 举报记录返回对象 —— 举报功能（2026-11-18）。
 *
 * <p>用户侧与管理端共用：用户提交后回执、管理员列表展示。
 * 枚举名 + 中文一起下发（前端不自行维护枚举翻译，总指令第二十七条）。
 */
@Data
public class ReportVO {

    private Long id;

    // ---------------- 举报对象 ----------------

    private String targetType;
    private String targetTypeLabel;

    private Long targetId;

    /** 商品标题（便于管理员直接判断，不用再点进商品页） */
    private String productTitle;

    /** 商品当前状态（枚举名 + 中文），管理员处理后能立刻看出是否已下架 */
    private String productStatus;
    private String productStatusLabel;

    // ---------------- 举报人 ----------------

    private Long reporterId;
    private String reporterNickname;

    // ---------------- 举报内容 ----------------

    private String reasonType;
    private String reasonTypeLabel;

    private String description;

    // ---------------- 处理情况 ----------------

    private String status;
    private String statusLabel;

    private Long handleBy;
    private String handleNote;
    private LocalDateTime handleTime;

    private LocalDateTime createTime;
}
