package com.campus.market.dto;

import com.campus.market.entity.User;
import com.campus.market.enums.UserRole;
import com.campus.market.enums.UserStatus;
import lombok.Builder;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 用户视图（本人视角 / 管理员视角）—— 含本人可见的完整资料。
 *
 * <p><b>绝不包含 password 字段</b>。这是从实体转 VO 的第一原则：
 * 实体带什么就序列化什么的话，迟早把密码哈希漏给前端。
 *
 * <p>信誉分来自 user_credit 表（唯一的权威来源，user 表不冗余），
 * 因此它由 Service 单独查出后传入，不在 from() 里查库。
 */
@Data
@Builder
public class UserVO {

    private Long id;
    private String username;
    private String nickname;

    /** 角色编码，前端判断权限用 */
    private String role;
    /** 角色中文，页面直接展示用（避免前端再维护一份映射） */
    private String roleLabel;

    private String avatar;
    /** 手机号：仅本人与管理员可见（总指令第二十六条） */
    private String phone;
    private String email;
    private String college;
    private String studentNo;
    private String bio;

    private String status;
    private String statusLabel;

    /** 信誉分，来自 user_credit。尚未初始化时为 null */
    private Integer creditScore;

    private LocalDateTime createTime;

    /**
     * 实体 → VO。
     *
     * @param user        用户实体
     * @param creditScore 信誉分（由 Service 从 user_credit 查得，可为 null）
     */
    public static UserVO from(User user, Integer creditScore) {
        if (user == null) {
            return null;
        }
        UserRole role = user.getRole() == null ? UserRole.USER : user.getRole();
        UserStatus status = user.getStatus() == null ? UserStatus.ACTIVE : user.getStatus();

        return UserVO.builder()
                .id(user.getId())
                .username(user.getUsername())
                .nickname(user.getNickname())
                .role(role.name())
                .roleLabel(role.getLabel())
                .avatar(user.getAvatar())
                .phone(user.getPhone())
                .email(user.getEmail())
                .college(user.getCollege())
                .studentNo(user.getStudentNo())
                .bio(user.getBio())
                .status(status.name())
                .statusLabel(status.getLabel())
                .creditScore(creditScore)
                .createTime(user.getCreateTime())
                .build();
    }
}
