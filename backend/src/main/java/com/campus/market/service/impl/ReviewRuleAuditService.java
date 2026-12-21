package com.campus.market.service.impl;

import com.campus.market.common.BusinessException;
import com.campus.market.common.ResultCode;
import com.campus.market.service.ReviewAuditService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 评价内容规则审核器 {@code review-rule-v1} —— {@link ReviewAuditService} 的规则引擎实现。
 *
 * <p><b>与商品审核规则引擎（{@code RuleEngineAuditService}）的设计对齐</b>：
 * 纯内存计算 ⇒ 零外部调用、零成本、可离线跑、同输入必得同输出；
 * 词表与阈值只在本类持有，前端不持有任何判定逻辑。
 *
 * <p><b>口径比商品审核更严：命中即拒</b>（评价没有人工复核队列，转人工等于没有出口，
 * 见 {@link ReviewAuditService} 接口注释）。四个阻断类目：
 * <ol>
 *   <li><b>辱骂 / 人身攻击</b>——评价区最常见的"不良发言"，命中即拒；</li>
 *   <li><b>色情低俗</b>——命中即拒；</li>
 *   <li><b>违规内容 / 欺诈话术</b>——与商品审核同源的违禁词、欺诈词；</li>
 *   <li><b>平台外联系方式 / 广告导流</b>——评价是公开区（商品页 + 对方"收到的评价"都可见），
 *       出现微信号 / QQ / 手机号 / 二维码 / 引流话术一律拒（比商品审核的"累加转人工"更严）。</li>
 * </ol>
 *
 * <p><b>刻意不做的词</b>：如"垃圾""慢""骗子"这类差评常用词——
 * 差评本身是正当表达，过滤差评会毁掉评价体系；只过滤辱骂与导流，不代用户"和谐"正常批评。
 */
@Slf4j
@Service
public class ReviewRuleAuditService implements ReviewAuditService {

    @Value("${campus.audit.review-agent-version:review-rule-v1}")
    private String agentVersion;

    // ------------------------------------------------------------------ 词表

    /** 辱骂 / 人身攻击 —— 命中即拒 */
    private static final List<String> ABUSE_WORDS = List.of(
            "傻逼", "煞笔", "傻比", "傻b", "傻B", "脑残", "白痴", "智障", "蠢货", "弱智",
            "贱人", "婊子", "婊", "混蛋", "王八蛋", "狗东西", "畜生",
            "去死", "死全家", "全家死", "滚蛋", "滚你", "臭傻", "low逼", "逼样");

    /** 色情低俗 —— 命中即拒 */
    private static final List<String> PORN_WORDS = List.of(
            "约炮", "援交", "裸聊", "卖淫", "招嫖", "一夜情", "色情服务", "上门服务",
            "黄色网站", "一夜情", "情色");

    /** 违规内容 / 欺诈话术 —— 与商品审核词表同源（评价里出现同样不可容忍） */
    private static final List<String> PROHIBITED_WORDS = List.of(
            "代写论文", "代考", "替考", "枪手", "考试答案", "四六级答案", "真题答案",
            "管制刀具", "仿真枪", "电击器", "处方药", "管制药品", "毒品", "假证",
            "银行卡出租", "银行卡出售", "套现",
            "刷单", "博彩", "赌博", "洗钱", "外挂",
            "先付款", "先转账", "私下转账", "微信转账", "定金不退", "脱离平台", "不走平台");

    /** 平台外联系方式 / 广告导流 —— 评价是公开区，命中即拒 */
    private static final List<String> CONTACT_WORDS = List.of(
            "微信号", "微信", "weixin", "wechat", "扣扣", "qq号", "QQ号", "二维码",
            "加我", "加群", "扫码", "关注公众号", "私聊我", "看主页");

    /** 手机号 / QQ 号数字化匹配 */
    private static final Pattern PHONE = Pattern.compile("1[3-9]\\d{9}");

    // ------------------------------------------------------------------ 入口

    @Override
    public String agentVersion() {
        return agentVersion;
    }

    @Override
    public void check(String content) {
        if (content == null || content.isBlank()) {
            return;
        }
        String text = content.trim();

        Set<String> categories = new LinkedHashSet<>();
        List<String> abuse = hits(text, ABUSE_WORDS);
        List<String> porn = hits(text, PORN_WORDS);
        List<String> prohibited = hits(text, PROHIBITED_WORDS);
        List<String> contact = new ArrayList<>(hits(text, CONTACT_WORDS));
        if (PHONE.matcher(text).find()) {
            contact.add("手机号");
        }

        if (!abuse.isEmpty()) {
            categories.add("辱骂或人身攻击");
        }
        if (!porn.isEmpty()) {
            categories.add("色情低俗内容");
        }
        if (!prohibited.isEmpty()) {
            categories.add("违规或欺诈内容");
        }
        if (!contact.isEmpty()) {
            categories.add("平台外联系方式或广告导流");
        }

        if (categories.isEmpty()) {
            log.debug("[review-audit][{}] 评价内容合规", agentVersion);
            return;
        }

        log.info("[review-audit][{}] 评价内容被拒：命中类目={} 用户={}",
                agentVersion, String.join("、", categories),
                com.campus.market.security.SecurityUtils.getCurrentUserIdOrNull());
        throw new BusinessException(ResultCode.PARAM_ERROR,
                "评价未通过自动审核（命中：" + String.join("、", categories)
                        + "）。请删除相关内容后重新提交；如认为判断有误，可联系平台管理员复核");
    }

    // ------------------------------------------------------------------ 工具

    /** 词表命中（返回命中的词，去重保序；仅用于日志留痕，不进用户可见文案） */
    private List<String> hits(String text, List<String> words) {
        List<String> result = new ArrayList<>();
        String lower = text.toLowerCase();
        for (String word : words) {
            boolean matched = word.matches("[a-zA-Z]+") ? lower.contains(word.toLowerCase()) : text.contains(word);
            if (matched && !result.contains(word)) {
                result.add(word);
            }
        }
        return result;
    }
}
