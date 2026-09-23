package com.campus.market.service;

import com.campus.market.dto.CreditVO;
import com.campus.market.entity.UserCredit;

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
     * @param userId 被重算的用户ID
     * @return 重算后的 {@code user_credit} 行
     */
    UserCredit recalculate(Long userId);

    /**
     * 查信誉明细（只读投影）。用户不存在时抛 410。
     *
     * @param userId 目标用户ID
     * @return 信誉明细
     */
    CreditVO getCreditDetail(Long userId);
}
