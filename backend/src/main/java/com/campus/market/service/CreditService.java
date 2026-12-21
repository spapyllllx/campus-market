package com.campus.market.service;

import com.campus.market.dto.CreditLogVO;
import com.campus.market.dto.CreditVO;
import com.campus.market.entity.UserCredit;

import java.util.Collection;
import java.util.List;
import java.util.Set;

/**
 * 用户信誉服务 —— P14（接口契约 §8.12）。
 *
 * <p><b>核心设计：全量重算，而不是增量累加。</b>
 *
 * <p>为什么不用"评价时 +2 / -1 直接改分数"：增量写一旦遇到重试、并发、
 * 历史数据补录就会<b>静默漂移</b>，且漂移无法自愈（分数错了只能人工改库）。
 * 这里把 {@code review} / {@code trade} 当作<b>唯一事实来源</b>，
 * {@code user_credit} 当作<b>派生表</b>：每次重算都从零扫一遍事实表，
 * 因此幂等、可重放、可自愈 —— 任何时候手动调一次重算，分数都会回到正确值。
 *
 * <p>扣分规则（总计划第五章第 4 条，P1 建表注释已固化）：
 * <pre>
 *   5星 +2 / 4星 +1 / 3星 0 / 2星 -1 / 1星 -2，基准 100，clamp 到 [0,100]
 * </pre>
 *
 * <p>调用方只有两个（都由后端业务动作触发，<b>没有任何前端写入入口</b>）：
 * <ul>
 *   <li>{@code ReviewServiceImpl#create} —— 评价落库后重算<b>被评价人</b>；</li>
 *   <li>{@code TradeServiceImpl#complete / #cancel} —— 交易终态后重算<b>买卖双方</b>的交易计数。</li>
 * </ul>
 */
public interface CreditService {

    /**
     * 全量重算指定用户的信誉分与统计字段并落库。
     *
     * <p>幂等：同样的事实数据重算任意次结果一致。
     * 无 {@code user_credit} 记录时自动补一行（防御：历史账号 / 数据修复场景）。
     *
     * <p><b>2026-11-18 违约联动扩展</b>：分数公式从「100 + Σ(review 星级增量)」扩为
     * 「100 + Σ(review 星级增量) + <b>Σ(credit_log.delta)</b>」—— credit_log 是
     * 非评价类调分（交易违约扣分、预留的管理员人工调整）的事实表，
     * 重算读它而不是读上一次的分数，保持幂等、可自愈。
     *
     * @param userId 被重算的用户ID
     * @return 重算后的 {@code user_credit} 行
     */
    UserCredit recalculate(Long userId);

    /**
     * 确认交易违约后的扣分入口（2026-11-18 违约与售后处理 L1）。
     *
     * <p>写一条 {@code credit_log}（reason={@code TRANSACTION_BREACH}、ref_type={@code TRANSACTION}、
     * ref_id=交易ID、delta=负的违约扣分配置值、remark="交易违约扣分"），随后重算违约方信誉。
     * 同一交易的违约只允许判定一次：服务层先查 + DB 唯一键 {@code uk_credit_log_ref} 兜底，
     * 重复调用抛 409。**调用前提：管理员已在管理员接口确认**（本方法不做角色校验）。
     *
     * @param tradeId       违约所属交易ID（ref_id）
     * @param breachUserId  违约方用户ID（被扣分人）
     * @return 扣分并重算后的 {@code user_credit} 行（含扣分后的分数）
     */
    UserCredit applyTransactionBreach(Long tradeId, Long breachUserId);

    /**
     * 交易资格门槛校验（2026-11-18 违约与售后处理联动）：信誉分低于阈值的用户不能发起 / 接受交易。
     *
     * <p>阈值进后端配置 {@code campus.credit.trade-min-score}（默认 40，可用环境变量
     * {@code CAMPUS_CREDIT_TRADE_MIN_SCORE} 覆盖，前端不可改）。低于阈值抛 403，
     * message 带当前分数与阈值；配置 ≤ 0 表示关闭拦截（方便演示/回滚）。
     * 用户从未产生过 user_credit 行时按基准分 100 处理（新用户天然可交易）。
     *
     * @param userId 待校验用户ID（交易发起人 / 接受人）
     * @param action 动作描述，拼进提示文案（如「发起交易」「接受交易」）
     */
    void requireTradeEligible(Long userId, String action);

    /**
     * 查信誉明细（只读投影）。用户不存在时抛 410。
     *
     * @param userId 目标用户ID
     * @return 信誉明细
     */
    CreditVO getCreditDetail(Long userId);

    /**
     * 信誉分加分 / 扣分明细（2026-11-19，spapy 要求新增）。
     *
     * <p>两条来源合并成一条倒序时间线：
     * <ol>
     *   <li><b>评价加减分</b>：从 {@code review}（被评价人=userId）即时推导 ——
     *       按 5★+2 / 4★+1 / 3★0 / 2★-1 / 1★-2 换算 delta。评价可编辑/删除，分数是全量重算的，
     *       明细也按**当前**事实推导（而不是历史流水），保证「明细 Σdelta + 基准 + credit_log」与当前分数自洽；</li>
     *   <li><b>非评价类调分</b>：{@code credit_log} 事实表（目前只有交易违约扣分）。</li>
     * </ol>
     *
     * <p>权限由接口层控制（{@code requireSelfOrAdmin}），服务层不再校验角色。
     *
     * @param userId 目标用户ID（不存在抛 410）
     * @return 按时间倒序的明细列表（人数少时为短列表，不分页；明细条目含说明与关联ID）
     */
    List<CreditLogVO> getCreditChangeLogs(Long userId);

    /**
     * 全部"已确认违约"的交易ID（2026-11-18，管理员违约工作台用）。
     *
     * <p>判据 = {@code credit_log} 里存在 {@code reason=TRANSACTION_BREACH} 且
     * {@code ref_type=TRANSACTION}、{@code ref_id=交易ID} 的记录。
     * 管理端列表既用它给每行打「已确认/待处理」标记，也用它做
     * {@code breachConfirmed} 筛选（先取集合再 IN/NOT IN，保证分页总数正确）。
     *
     * @return 已确认违约的交易ID集合（永不为 null）
     */
    Set<Long> confirmedBreachTradeIds();
}
