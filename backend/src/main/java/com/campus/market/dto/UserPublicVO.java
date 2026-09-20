package com.campus.market.dto;

import com.campus.market.entity.User;
import lombok.Builder;
import lombok.Data;

/**
 * 用户公开资料 —— 商品详情页展示"卖家信息"时使用的视角。
 *
 * <p>与 {@link UserVO} 的区别：只保留买家了解卖家所需的最小信息，
 * <b>不含手机号、邮箱、学号</b>。总指令第二十六条要求不在公开页面暴露私人联系方式，
 * 平台内沟通走站内消息（P10），不靠手机号。
 *
 * <p>这个 VO 的存在意义是把"脱敏"固化在类型上：
 * 接口返回 {@code UserPublicVO} 就在编译期保证不会误带敏感字段，
 * 比在每个接口里手动删字段可靠得多。
 */
@Data
@Builder
public class UserPublicVO {

    private Long id;
    private String nickname;
    private String avatar;
    private String college;
    private String bio;
    /** 卖家信誉分 —— 买家判断要不要交易的关键依据，属于公开信息 */
    private Integer creditScore;

    public static UserPublicVO from(User user, Integer creditScore) {
        if (user == null) {
            return null;
        }
        return UserPublicVO.builder()
                .id(user.getId())
                .nickname(user.getNickname())
                .avatar(user.getAvatar())
                .college(user.getCollege())
                .bio(user.getBio())
                .creditScore(creditScore)
                .build();
    }
}
