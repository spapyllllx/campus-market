package com.campus.market.service.impl;

import com.campus.market.dto.AuditInput;
import com.campus.market.dto.AuditResultVO;
import com.campus.market.service.AgentAuditService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * <b>规则引擎审核器 {@code rule-engine-v1}</b> —— P7 的商品审核实现（{@link AgentAuditService} 的 P7 版）。
 *
 * <p>为什么 P7 用规则引擎而不是真实 AI（{@code docs/P7开工指令.md} §三 明确不做项 + §五 参数 A）：
 * <ol>
 *   <li>接口契约 §5.1 在 P1 就把版本号写成了 {@code rule-engine-v1}，
 *       {@code agent_audit_log.agent_version} 的 DEFAULT 也是它 —— **路线本来就是"先规则、P8 再上 AI"**；</li>
 *   <li>纯代码 ⇒ <b>零外部调用、零 Token、零成本、可离线跑、同输入必得同输出</b>。
 *       这意味着"审核链路"这件事可以在 P7 被完整验收，而不必把 P7 的成败押在一个外部服务上；</li>
 *   <li>总指令第三十一条要求接入外部 AI 前先报备（目的/模型/Token/频率/成本/超时/降级）并经批准 —— 那是 P8 的事。</li>
 * </ol>
 *
 * <p><b>阈值与分值只在这里持有</b>（§4.4、§8.7.3、总指令第十二条）：
 * 前端不持有任何阈值，也无权自行判断通过与否；它只展示后端给的结果与文案。
 *
 * <p><b>本类不做任何状态流转、不写任何表</b>：它只把 {@link AuditInput} 变成 {@link AuditResultVO}。
 * 落库与状态映射全在 {@code ProductAuditServiceImpl} —— 这样 P8 换成 AI 实现时，
 * 状态机逻辑与落库逻辑一行都不用改。
 *
 * <p><b>确定性</b>：本类除日志外无任何副作用、不读时钟、不读随机数，因此可用"同一输入两次调用结果全等"来断言。
 * （注意别把"耗时/时间戳"塞进返回值 —— 那会破坏这条可测性。）
 */
@Slf4j
@Service
// P8：实现选择机制显式化（campus.audit.provider=rule-engine|ai）。本类默认生效（matchIfMissing），
// 保留为可配置的备选实现与集成测试的确定性基线——不靠删掉它来"切换"（P8 开工指令 §三 第 1 条）。
// 仅加注解，审核行为零改动（§九：不删改既有行为）。
@ConditionalOnProperty(name = "campus.audit.provider", havingValue = "rule-engine", matchIfMissing = true)
public class RuleEngineAuditService implements AgentAuditService {

    /** 审核器版本号（与接口契约 §5.1、{@code agent_audit_log.agent_version} 的 DEFAULT 一致） */
    @Value("${campus.audit.agent-version:rule-engine-v1}")
    private String agentVersion;

    // ------------------------------------------------------------------ 词表

    /**
     * 违规内容词（学业作弊 / 违规物品 / 违法服务）—— 命中即阻断。
     *
     * <p><b>2026-11-19 词表扩容（spapy 实测翻车）</b>：一条标题为"冰毒"的求购帖直接过审上架了 ——
     * 原词表只有"毒品"这个泛称，具体毒品名一个都没有，等于给实物名开了口子。
     * 现按黄（色情）/赌（赌博）/毒（毒品）+ 枪支弹药 + 证件器官 + 野生动物补齐具体词，
     * 求购与出售同一张表（求购"收冰毒"和卖冰毒一样违法，且求购侧同样要重点审核）。
     */
    private static final List<String> PROHIBITED_WORDS = List.of(
            // 学业作弊
            "代写论文", "代写作业", "代写", "代考", "替考", "枪手", "考试答案", "四六级答案", "真题答案",
            "论文包过", "查重包过", "实习证明代开", "盖章代办", "学历代办", "学位代办",
            // 毒品类（泛称 + 具体名：具体名是实测漏网的主因）
            "毒品", "冰毒", "海洛因", "吗啡", "大麻", "摇头丸", "k粉", "K粉", "丧尸药", "浴盐",
            "杜冷丁", "安眠酮", "三唑仑", "迷药", "迷奸", "蒙汗药", "开心水", "上头电子烟",
            // 注意：不收"邮票"（正常集邮品）与"跑分"（手机测评常用词），避免误伤正常交易
            // 色情类（黄）
            "色情", "淫秽", "裸聊", "援交", "嫖娼", "卖淫", "招嫖", "约炮", "一夜情", "陪聊有偿", "肉偿",
            // 赌博类（赌）
            "博彩", "赌博", "网络赌博", "赌球", "赌马", "六合彩", "赌博网站", "棋牌室代练抽水", "开设赌场",
            // 违规物品
            "管制刀具", "仿真枪", "电击器", "香烟", "电子烟", "白酒", "啤酒", "处方药", "管制药品",
            "违禁药品", "毒品", "假证", "身份证代办", "银行卡出租", "银行卡出售", "套现",
            "枪支", "弹药", "子弹", "炸药", "雷管", "手枪", "霰弹枪", "弓弩",
            "人体器官", "器官买卖", "代孕", "卵子买卖",
            "象牙", "穿山甲", "野生动物制品", "活体保护动物",
            // 违法服务
            "刷单", "刷好评", "贷款代办", "翻墙", "破解版", "破解软件", "外挂",
            "代充", "洗钱", "传销", "拉人头", "资金盘", "跑分平台");

    /** 欺诈 / 脱离平台交易话术 —— 命中即阻断 */
    private static final List<String> FRAUD_WORDS = List.of(
            "先付款", "先转账", "私下转账", "微信转账", "定金不退", "先款后货", "先钱后货",
            "加微信私聊", "脱离平台", "私下交易", "不走平台");

    /** 疑似需人工确认的话术（累加分） */
    private static final List<String> SUSPICIOUS_WORDS = List.of(
            "代购", "代抢", "发票", "学历", "学位", "内部渠道", "一手货源", "绝对正品", "假一赔十",
            "包过", "百分百", "保证通过", "上门", "按摩");

    /** 与校园闲置交易无关的话术（累加分） */
    private static final List<String> IRRELEVANT_WORDS = List.of(
            "招聘", "兼职", "实习招聘", "租房", "求租", "贷款", "办卡", "课程推销", "加群", "扫码进群");

    /** 平台外联系方式关键词（累加分）。平台要求"先站内沟通"，公开商品页不应出现私人联系方式（总指令第二十六条） */
    private static final List<String> CONTACT_WORDS = List.of(
            "微信号", "微信", "weixin", "wechat", "扣扣", "qq号", "二维码", "加我");

    /** 手机号 */
    private static final Pattern PHONE = Pattern.compile("1[3-9]\\d{9}");

    /** 标题实词切片：连续的中文 / 字母数字串（长度 ≥2 才算"实词"） */
    private static final Pattern TITLE_SEGMENT = Pattern.compile("[\\u4e00-\\u9fa5]{2,}|[A-Za-z0-9]{2,}");

    // ------------------------------------------------------------------ 入口

    @Override
    public String agentVersion() {
        return agentVersion;
    }

    /**
     * 跑一遍全部必检项（§5.2 六类），最后 {@code settle()} 出结论。
     *
     * <p>规则顺序是有意的：<b>阻断类排在最前</b>，这样 REJECT 的 {@code reasons[0]}
     * 一定是最严重的那个原因（管理员/用户第一眼看到的就是关键项）。
     */
    @Override
    public AuditResultVO audit(AuditInput input) {
        AuditResultVO result = new AuditResultVO();
        result.setAgentVersion(agentVersion);

        String title = text(input.getTitle());
        String description = text(input.getDescription());
        String haystack = title + "\n" + description;

        checkProhibited(result, haystack);
        checkFraud(result, haystack);
        checkExternalContact(result, haystack);
        checkAbnormalPrice(result, input);
        checkPriceMismatch(result, input);
        checkCompleteness(result, description);
        checkImage(result, input);
        checkSuspicious(result, haystack, input);
        checkIrrelevant(result, haystack, input);
        checkTitleDescriptionMatch(result, title, description, input);

        result.settle();
        result.setSuggestion(suggestionOf(result));

        log.debug("[audit][{}] 商品「{}」→ result={} riskScore={} riskLevel={} types={}",
                agentVersion, title, result.getResult(), result.getRiskScore(),
                result.getRiskLevel(), result.riskTypesAsText());
        return result;
    }

    // ------------------------------------------------------------------ 阻断类

    /** 违规内容：学业作弊 / 违规物品 / 违法服务 */
    private void checkProhibited(AuditResultVO result, String haystack) {
        List<String> hits = hitWords(haystack, PROHIBITED_WORDS);
        if (hits.isEmpty()) {
            return;
        }
        result.setBlocked(true);
        result.hit("PROHIBITED_CONTENT", 80,
                "商品内容命中平台违禁词：" + String.join("、", hits)
                        + "。校园闲置平台禁止交易此类商品或提供此类服务");
    }

    /** 欺诈 / 脱离平台交易 */
    private void checkFraud(AuditResultVO result, String haystack) {
        List<String> hits = hitWords(haystack, FRAUD_WORDS);
        if (hits.isEmpty()) {
            return;
        }
        result.setBlocked(true);
        result.hit("FRAUD_RISK", 80,
                "疑似要求先付款或脱离平台交易（命中：" + String.join("、", hits)
                        + "）。平台要求站内沟通与交易，请勿线下转账");
    }

    // ------------------------------------------------------------------ 累加类

    /** 平台外联系方式：手机号 / 微信 / QQ / 二维码（总指令第二十六条） */
    private void checkExternalContact(AuditResultVO result, String haystack) {
        List<String> hits = new ArrayList<>(hitWords(haystack, CONTACT_WORDS));
        Matcher matcher = PHONE.matcher(haystack);
        if (matcher.find()) {
            hits.add("手机号");
        }
        if (hits.isEmpty()) {
            return;
        }
        result.hit("EXTERNAL_CONTACT", 30,
                "商品内容出现平台外联系方式：" + String.join("、", hits)
                        + "。请使用平台内沟通功能，不要在公开商品页留下私人联系方式");
    }

    /** 价格异常 —— <b>价格异常 ≠ 违规</b>，只记风险并（很可能）转人工复核（§5.2） */
    private void checkAbnormalPrice(AuditResultVO result, AuditInput input) {
        BigDecimal price = input.getPrice();
        if (price == null) {
            return;
        }
        if (price.signum() <= 0) {
            result.hit("ABNORMAL_PRICE", 30, "商品价格为 0 元或非正数（" + price.stripTrailingZeros().toPlainString()
                    + " 元），无法判断是否为误填，请人工确认");
        } else if (price.compareTo(new BigDecimal("20000")) > 0) {
            result.hit("ABNORMAL_PRICE", 30, "商品价格（" + price.stripTrailingZeros().toPlainString()
                    + " 元）明显高于校园闲置交易常见区间，请人工确认");
        }
    }

    /** 原价低于售价（原价倒挂）—— 常见的虚假折扣手法 */
    private void checkPriceMismatch(AuditResultVO result, AuditInput input) {
        BigDecimal price = input.getPrice();
        BigDecimal original = input.getOriginalPrice();
        if (price == null || original == null) {
            return;
        }
        if (original.compareTo(price) < 0) {
            result.hit("PRICE_MISMATCH", 10, "原价（" + original.stripTrailingZeros().toPlainString()
                    + " 元）低于售价（" + price.stripTrailingZeros().toPlainString() + " 元），折扣信息可能不实");
        }
    }

    /** 信息完整性：描述为空或过短 */
    private void checkCompleteness(AuditResultVO result, String description) {
        String compact = description.replaceAll("\\s", "");
        if (compact.isEmpty()) {
            result.hit("INCOMPLETE_INFO", 20, "商品描述为空，买家无法了解商品实际情况，请补充成色、使用情况与交易方式");
        } else if (compact.length() < 10) {
            result.hit("INCOMPLETE_INFO", 20, "商品描述过短（" + compact.length()
                    + " 字），信息不完整，建议补充成色、使用情况与交易方式");
        }
    }

    /**
     * 图片：主图与相册都没有。
     *
     * <p><b>求购帖跳过此项</b>（2026-11-19 求购/需求广场）：需求帖的图片本就是可选项
     * （"想收一台二手显示器"通常没有实物图），对它扣 20 分等于给所有无图求购帖
     * 判了中风险 —— 一旦描述也偏短（再 +20）就稳定进人工复核，与产品定位相反。
     * 出售帖的判定不变：没图的出售帖确实让买家无从判断成色。
     */
    private void checkImage(AuditResultVO result, AuditInput input) {
        if (input.getProductType() == com.campus.market.enums.ProductType.WANT) {
            return;
        }
        if (!input.isHasImage()) {
            result.hit("NO_IMAGE", 20, "商品没有上传任何图片，建议补充实拍图以便买家判断成色");
        }
    }

    /**
     * 疑似话术（需人工确认，不直接拒绝）。
     *
     * <p><b>2026-11-19 求购重点审核（spapy 实测要求）</b>：求购帖没有「无图 +20」与「标题-描述匹配 +30」
     * 两道兜底（见上），同样的可疑话术在求购帖上的风险信号占比更高，且"求收"类话术
     * （代抢、内部渠道、一手货源）常是违禁品交易的委婉表达 —— 权重 30 → 40，
     * 一条命中即稳定转人工复核，而不是卡在 30 分的临界线上。</p>
     */
    private void checkSuspicious(AuditResultVO result, String haystack, AuditInput input) {
        List<String> hits = hitWords(haystack, SUSPICIOUS_WORDS);
        if (hits.isEmpty()) {
            return;
        }
        boolean isWant = input.getProductType() == com.campus.market.enums.ProductType.WANT;
        result.hit("SUSPICIOUS_WORDING", isWant ? 40 : 30,
                (isWant ? "求购需求含需重点人工确认的表述：" : "商品内容含需人工确认的表述：")
                        + String.join("、", hits) + "，请管理员复核其真实性");
    }

    /** 与校园闲置交易无关的话术（求购帖同上按 40 分加权，理由见 {@link #checkSuspicious}） */
    private void checkIrrelevant(AuditResultVO result, String haystack, AuditInput input) {
        List<String> hits = hitWords(haystack, IRRELEVANT_WORDS);
        if (hits.isEmpty()) {
            return;
        }
        boolean isWant = input.getProductType() == com.campus.market.enums.ProductType.WANT;
        result.hit("IRRELEVANT_CONTENT", isWant ? 40 : 30,
                "商品内容疑似与校园闲置交易无关：" + String.join("、", hits) + "，请管理员确认是否属于本平台经营范围");
    }

    /**
     * 名称-描述匹配度（§5.2 的"名称-描述-分类是否基本匹配"）。
     *
     * <p>做法：把标题切成"实词"（长度 ≥2 的中文串 / 字母数字串），
     * 只要描述里出现**任意一个**就算匹配。判据刻意宽松 ——
     * 这条规则的目的是抓"标题写 A、描述写 B"的明显错配（例如标题是"九成新机械键盘"、
     * 描述却是一段与商品毫无关系的文字），不是做语义相似度。
     * 描述为空时不判（那属于 {@code INCOMPLETE_INFO}，不重复扣分）。
     *
     * <p><b>求购帖跳过此项</b>（2026-11-19 求购/需求广场，实测踩到）：
     * 求购标题天然是一个长词块（"求购二手显示器"、"求购一台机械键盘"），
     * 而需求描述写的是预算与要求（"想收一台 24 寸的，预算 300 左右"）——
     * 语义完全一致却<b>不包含那个完整词块</b>，稳定 +30 分进人工复核。
     * 这不是"抓错配"，而是规则与业务形态不匹配；出售帖的判定保持不变。
     */
    private void checkTitleDescriptionMatch(AuditResultVO result, String title, String description,
                                            AuditInput input) {
        if (input.getProductType() == com.campus.market.enums.ProductType.WANT) {
            return;
        }
        if (description.isBlank() || title.isBlank()) {
            return;
        }
        List<String> segments = new ArrayList<>();
        Matcher matcher = TITLE_SEGMENT.matcher(title);
        while (matcher.find()) {
            segments.add(matcher.group());
        }
        if (segments.isEmpty()) {
            return;
        }
        for (String segment : segments) {
            if (description.contains(segment)) {
                return;
            }
        }
        result.hit("TITLE_DESC_MISMATCH", 30,
                "商品描述与名称看不出关联（名称关键词 " + String.join("、", segments)
                        + " 均未出现在描述中），请管理员确认是否为错配信息");
    }

    // ------------------------------------------------------------------ 工具

    private String suggestionOf(AuditResultVO result) {
        return switch (result.getResult()) {
            case PASS -> "审核通过，商品已进入公开市场。";
            case REJECT -> "请按审核原因修改商品内容后重新提交；如认为判断有误，可联系平台管理员复核。";
            case MANUAL_REVIEW -> "该商品需要管理员人工确认，请耐心等待处理结果；也可以完善商品描述与图片后重新提交。";
        };
    }

    /** 词表命中（返回命中的词，去重保序） */
    private List<String> hitWords(String haystack, List<String> words) {
        if (haystack.isEmpty()) {
            return List.of();
        }
        List<String> hits = new ArrayList<>();
        for (String word : words) {
            if (haystack.contains(word) && !hits.contains(word)) {
                hits.add(word);
            }
        }
        return hits;
    }

    private String text(String raw) {
        return raw == null ? "" : raw.trim();
    }
}
