# 产品 Backlog

> 编制日期：2026-11-03｜维护人：项目组｜关联文档：`docs/用户故事地图.md`、`docs/迭代记录.md`、`docs/接口契约.md`
> 说明：本 Backlog 是与用户故事地图配套的**可执行条目清单**。此前项目以「P0–P17 阶段」推进，未单独维护 Backlog，本次按实际交付回填；每条都标注**优先级、所属迭代、验收标准、实现证据**，未实现的条目集中在第四节，不混进已完成区。

## 〇、字段与规则

| 字段 | 取值 |
|---|---|
| 优先级 | **P0** = 闭环必需（缺了系统不成立）；**P1** = 演示/治理必需；**P2** = 体验优化 |
| 状态 | ✅ 已交付｜⚠️ 部分交付（注明缺什么）｜⬜ 未开始 |
| 类型 | 功能 / 质量 / 文档 / 环境 |

**规则**：① 新增需求必须先说明所属业务模块与在闭环中的位置，否则不入 Backlog；② 公共契约（表结构/接口/枚举/Agent 输出）变更必须先更新 `docs/接口契约.md`；③ 条目完成以「测试跑通」为准，不以「页面做出来」为准。

---

## 一、已交付条目

### 1. 用户与身份（模块：user）

| ID | 条目 | 优先级 | 迭代 | 验收标准 | 实现证据 | 状态 |
|---|---|---|---|---|---|---|
| BL-01 | 用户注册（用户名唯一、密码 BCrypt） | P0 | 一 | 重名报错；库中无明文口令 | `POST /auth/register`；`uk_user_username` | ✅ |
| BL-02 | 登录与 JWT 会话 | P0 | 一 | 无 token 访问受保护接口 401 | `POST /auth/login`、`GET /auth/me` | ✅ |
| BL-03 | 个人资料维护 / 改密 | P1 | 一 | 仅本人可改；公开接口不含手机号 | `PUT /users/me`、`PUT /users/me/password` | ✅ |
| BL-04 | 角色区分（USER / ADMIN）与资源归属校验 | P0 | 一 | A 改不了 B 的商品；普通用户访问 `/admin/**` 403 | `SecurityConfig`；P16 权限场景 | ✅ |
| BL-05 | 个人中心聚合（商品/收藏/交易/评价/信誉） | P1 | 二 | 五入口均可用 | `views/Profile.vue` | ✅ |

### 2. 商品与分类（模块：product / category）

| ID | 条目 | 优先级 | 迭代 | 验收标准 | 实现证据 | 状态 |
|---|---|---|---|---|---|---|
| BL-06 | 两级分类体系（10 + 34 = 44 条初始化） | P0 | 一 | 分类树接口返回 44 条 | `database/init_data.sql`、`GET /categories/tree` | ✅ |
| BL-07 | 商品发布（含成色/交易方式/图片），提交即待审核 | P0 | 一 | 发布后 `PENDING_REVIEW`，不出现在公开列表 | `POST /products` | ✅ |
| BL-08 | 商品编辑 / 删除 | P0 | 一 | 仅本人；已售出不可编辑；删除为逻辑删除 | `PUT /products/{id}`、`DELETE /products/{id}` | ✅ |
| BL-09 | 商品图片上传（多图 + 封面 + 排序） | P0 | 一 | 类型/大小校验；`sort_order` 生效 | `POST /products/{id}/images` | ✅ |
| BL-10 | 公开商品列表（仅审核通过且在售） | P0 | 一 | 待审/拒绝/人工复核/已售不进列表 | `GET /products` | ✅ |
| BL-11 | 关键词搜索 + 分类筛选 + 价格区间 + 排序 + 分页 | P0 | 一 | 排序字段白名单；空结果有明确空态 | `ProductQuery`、`PageQuery` | ✅ |
| BL-12 | 商品详情（图片/成色/交易方式/卖家信誉/动态按钮） | P0 | 一 | 非公开商品仅主人和管理员可见；SOLD 不能发起交易 | `GET /products/{id}` | ✅ |
| BL-13 | 我的商品（按状态分组 + 计数） | P1 | 一 | 状态为中文可读文案 | `GET /products/my`、`/my/stats` | ✅ |
| BL-14 | 商品主动下架（ON_SALE → OFF_SHELF） | P1 | 二 | 交易中的商品不可下架 | `PUT /products/{id}/status` | ✅ |
| BL-15 | 收藏 / 取消收藏 / 我的收藏 | P1 | 一·二 | 防重复（唯一键）、未登录不可收藏 | `POST/DELETE /products/{id}/favorite`、`GET /favorites` | ✅ |

### 3. 智能审核（模块：audit / agent）

| ID | 条目 | 优先级 | 迭代 | 验收标准 | 实现证据 | 状态 |
|---|---|---|---|---|---|---|
| BL-16 | 发布即审核，三态输出 PASS / REJECT / MANUAL_REVIEW | P0 | 一 | 状态机真值表唯一裁决 | `ProductAuditService` | ✅ |
| BL-17 | Agent 结构化输出（含风险分/风险类型/原因/建议/版本） | P0 | 一 | 字段齐全，风险分 0~100 | `docs/接口契约.md` §五；`chk_agent_risk_score` | ✅ |
| BL-18 | 规则引擎审核器（provider=rule-engine，零外部依赖） | P0 | 一 | 可完整演示三态 | `RuleEngineAuditService` | ✅ |
| BL-19 | AI 审核器（provider=ai，OpenAI 兼容接口） | P2 | 一 | 代码就位；**未接真实 key**（按总指令三十一条须报备） | `AiAuditService`、`AuditProperties` | ⚠️ 代码就位、未联真模型 |
| BL-20 | 审核日志全量落库（含 raw_output / 失败根因 / 耗时） | P0 | 一 | 一次审核一行 | `agent_audit_log` | ✅ |
| BL-21 | Agent 异常不默认通过，转人工并留错 | P0 | 一 | 失败落 `ERROR`，商品进入 `MANUAL_REVIEW` | 同上失败分支 | ✅ |
| BL-22 | 审核记录查询（商品维度审核历史） | P1 | 二 | AI 行与人工行分开可追溯 | `GET /products/{id}/audits` | ✅ |

### 4. 沟通（模块：conversation / message）

| ID | 条目 | 优先级 | 迭代 | 验收标准 | 实现证据 | 状态 |
|---|---|---|---|---|---|---|
| BL-23 | 商品维度发起会话（幂等唯一） | P0 | 二 | 同一买家同一商品只一个会话 | `POST /conversations`；`uk_conv_product_buyer` | ✅ |
| BL-24 | 收发消息与会话历史 | P0 | 二 | 仅会话双方可读写 | `GET/POST /conversations/{id}/messages` | ✅ |
| BL-25 | 未读计数与已读回执 | P1 | 二 | 标记后未读归零 | `POST /conversations/{id}/read` | ✅ |
| BL-26 | 会话列表（附商品与最后一条消息） | P1 | 二 | 按最近消息排序 | `GET /conversations` | ✅ |

### 5. 交易（模块：trade）

| ID | 条目 | 优先级 | 迭代 | 验收标准 | 实现证据 | 状态 |
|---|---|---|---|---|---|---|
| BL-27 | 发起交易（会话参与者 + 商品在售 + 价格快照） | P0 | 二 | 同一商品只能有一个进行中交易（行锁） | `POST /trades` | ✅ |
| BL-28 | 交易四态流转（PENDING/ACCEPTED/TRADING/COMPLETED/CANCELLED） | P0 | 二 | 非法流转被拒；服务层唯一裁决 | `TradeServiceImpl` | ✅ |
| BL-29 | 交易完成与商品 SOLD 联动（同事务） | P0 | 二 | 完成后商品必为 SOLD，不可再次发起 | P16 数据一致性实证 | ✅ |
| BL-30 | 取消交易并回退商品状态（TRADING → ON_SALE） | P1 | 二 | 已完成交易不可取消 | `POST /trades/{id}/cancel` | ✅ |
| BL-31 | 我的交易（角色 × 状态双维度筛选 + 分页） | P1 | 二 | 五档状态筛选正确 | `GET /trades?role=&status=`、`views/MyTrades.vue` | ✅ |

### 6. 评价与信誉（模块：review / credit）

| ID | 条目 | 优先级 | 迭代 | 验收标准 | 实现证据 | 状态 |
|---|---|---|---|---|---|---|
| BL-32 | 交易完成后双方互评（1~5 星 + 内容） | P0 | 二 | 未完成不可评；rating 1~5 | `POST /reviews`、`chk_review_rating` | ✅ |
| BL-33 | 防自评 / 防重复 / 防伪造 | P0 | 二 | 三重校验 + `uk_review_trade_reviewer` | `ReviewServiceImpl` | ✅ |
| BL-34 | 信誉分后端统一计算（5★+2 … 1★−2，0~100） | P0 | 二 | 前端调写方法返回 405 | `CreditService`、`chk_credit_score` | ✅ |
| BL-35 | 我的评价（我发表的 / 我收到的） | P1 | 二 | 双视角查询 | `GET /reviews?type=`、`views/MyReviews.vue` | ✅ |
| BL-36 | 信誉详情（分数/交易数/完成数/评价数/好评数） | P1 | 二 | 数字来自 `user_credit` | `GET /users/{id}/credit` | ✅ |

### 7. 管理员后台（模块：admin）

| ID | 条目 | 优先级 | 迭代 | 验收标准 | 实现证据 | 状态 |
|---|---|---|---|---|---|---|
| BL-37 | 待复核队列 + 人工通过/拒绝 + 意见回填 | P0 | 一 | 人工行写入 `product_audit`，不改写 AI 行 | `/admin/audits/**` 五接口 | ✅ |
| BL-38 | 用户查看（列表 + 详情） | P1 | 一·二 | 只读，不提供越权改分 | `GET /admin/users`、`/{id}` | ✅ |
| BL-39 | 分类维护（增/改/删） | P1 | 一 | 被引用分类不可硬删 | `/admin/categories/**` | ✅ |
| BL-40 | 数据统计（用户/商品/交易/审核/人工复核等） | P1 | 二 | 全部真实聚合，零静态数字 | `GET /admin/stats/overview` | ✅ |
| BL-41 | 后台统一工作区（侧边栏 + 路由分区） | P2 | 三 | `/admin/{stats,audits,categories}` 可切换 | `views/admin/AdminLayout.vue` | ✅ |

### 8. 质量、环境与文档（类型：质量 / 环境 / 文档）

| ID | 条目 | 优先级 | 迭代 | 验收标准 | 实现证据 | 状态 |
|---|---|---|---|---|---|---|
| BL-42 | 后端单元/集成测试基线 | P0 | 二 | 98 例全绿 | `backend/src/test`；`mvn -o test` | ✅ |
| BL-43 | HTTP 冒烟（各阶段 + P16 全量 47 项） | P0 | 一·二 | 47/0 | `scripts/*_smoke.py` | ✅ |
| BL-44 | 浏览器 E2E 主链路（19 步 + 12 截图） | P1 | 二 | 19/0 | `scripts/e2e_p16/` | ✅ |
| BL-45 | 数据库约束自检脚本（唯一/CHECK/外键全触发） | P1 | 一 | 全部约束真实生效 | `database/_probe_constraints.sql` | ✅ |
| BL-46 | 敏感配置外置 + 缺失快速失败 | P0 | 一 | 库中无口令；缺变量启动失败 | `docker/.env`、`docker/.env.example` | ✅ |
| BL-47 | 本项目环境陷阱沉淀（端口/字符集/占位符/IPv6） | P1 | 一·二·三 | 纪要可查、可复现 | `docs/项目纪要.md`、`docs/环境与工具约定.md` | ✅ |
| BL-48 | 文档体系（纪要/契约/计划/演示/答辩/视觉规约/迭代/故事/Backlog/UML） | P1 | 一~三 | 十份文档互相引用不缺链 | `docs/` | ✅ |

---

## 二、度量

| 指标 | 数值 |
|---|---|
| Backlog 条目总数 | 48 |
| ✅ 已交付 | 47（含 BL-19 部分：代码就位未联真模型） |
| ⚠️ 部分交付 | 1（BL-19） |
| 按迭代 | 迭代一 26 条 / 迭代二 18 条 / 迭代三 3 条（BL-05 等跨迭代条目计入首交迭代） |
| P0 条目 | 24，全部 ✅（BL-19 为 P2） |

---

## 三、未交付 / 待办（明确不入"已完成"）

| ID | 条目 | 优先级 | 原因 | 建议排期 | 关联 |
|---|---|---|---|---|---|
| TD-01 | **CodeArts 平台部署**（代码托管 + 流水线 + 演示环境） | P1 | 当前为本机部署（5173/8081/13308），未上云 | 若课程硬性要求，单独安排一次部署演练 | `docs/迭代记录.md` §六 |
| TD-02 | 孤儿图片清理小工具（删除商品后磁盘图未清） | P2 | 不影响闭环，P17 已登记为开放项 | 迭代四候选 | `docs/答辩材料.md` §8 |
| TD-03 | 后台统计增加时间维度（日/周趋势） | P2 | 当前仅总量快照 | 迭代四候选 | 同上 |
| TD-04 | 真实大模型接入（provider=ai 联调） | P2 | 须按总指令三十一条报备成本/超时/降级 | 需负责人批准后启动 | BL-19 |
| TD-05 | 迭代三的 E2E 回归（界面重构后未跑浏览器验证） | P1 | 仅做了构建校验 | **演示前必做**：按 `docs/演示手册.md` 走主链路 | `docs/迭代记录.md` §四 |
| TD-06 | Git 迭代基线 tag（`v1.0-iter1` / `iter2` / `iter3`） | P2 | 历史无 tag，仅以 commit 区间替代 | 本次补齐文档后补打 tag | `docs/迭代记录.md` §七 |

> 排期建议：TD-05 优先（影响演示可信度）→ TD-06（成本极低，补版本痕迹）→ TD-01（若课程强制）→ 其余按迭代四处理。
