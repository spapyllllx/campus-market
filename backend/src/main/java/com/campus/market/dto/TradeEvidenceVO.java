package com.campus.market.dto;

import com.campus.market.entity.TradeEvidence;
import lombok.Data;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * 违约/售后证据视图（2026-11-20，用户侧与管理员侧共用）。
 *
 * <p>在 {@link TradeEvidence} 之上补齐展示字段：提交人昵称与其在交易中的角色
 * （买家/卖家 —— 管理员看到证据时需要知道"这是谁说的"，单看 userId 没有信息量）。
 */
@Data
public class TradeEvidenceVO {

    private Long id;

    private Long tradeId;

    /** 提交人用户ID */
    private Long userId;

    /** 提交人昵称（实时查 user，不落快照） */
    private String userNickname;

    /** 提交人在本笔交易中的角色：BUYER / SELLER */
    private String userRole;

    /** 提交人角色中文（买家 / 卖家） */
    private String userRoleLabel;

    /** 证据说明 */
    private String content;

    /** 证据图片 URL 列表（已从 JSON 数组解析；无图为空列表，永不为 null） */
    private List<String> images = new ArrayList<>();

    private LocalDateTime createTime;

    /** 实体 → VO（images JSON 由调用方解析后传入，解析失败按无图处理——证据文字仍然有效） */
    public static TradeEvidenceVO from(TradeEvidence e, String nickname, String role, String roleLabel, List<String> images) {
        TradeEvidenceVO vo = new TradeEvidenceVO();
        vo.setId(e.getId());
        vo.setTradeId(e.getTradeId());
        vo.setUserId(e.getUserId());
        vo.setUserNickname(nickname);
        vo.setUserRole(role);
        vo.setUserRoleLabel(roleLabel);
        vo.setContent(e.getContent());
        if (images != null) {
            vo.setImages(images);
        }
        vo.setCreateTime(e.getCreateTime());
        return vo;
    }
}
