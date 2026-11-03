# UML 模型

> 编制日期：2026-11-03｜依据：`backend/src/main/java/com/campus/market/**`（实体/服务/枚举）、`database/schema.sql`、`docs/接口契约.md`
> 说明：下图均为 **PlantUML 源码**（课程模板见 `UML_源程序模板_PlantUML.puml`），可直接粘贴到 <https://www.plantuml.com/plantuml/uml/> 或本地 IDE 插件渲染成图片。每张图后附「读图要点」，说明图与代码的对应关系，避免图是图、代码是代码。
> 命名一致性：类名/表名/枚举值全部与当前代码一致（`ProductStatus` 10 态、`TradeStatus` 5 态），未做理想化改写。

---

## 一、用例图（Use Case Diagram）

```plantuml
@startuml
left to right direction
skinparam packageStyle rectangle

actor "学生用户\n（买家 / 卖家）" as U
actor "管理员" as A
actor "商品审核 Agent\n（系统参与者）" as AG <<system>>

rectangle "校园智能闲置物品交易与管理系统" {
  package "身份" {
    usecase "注册 / 登录" as UC1
    usecase "维护个人资料" as UC2
    usecase "查看个人中心" as UC3
  }
  package "商品" {
    usecase "发布商品（含图片）" as UC4
    usecase "编辑 / 删除 / 下架商品" as UC5
    usecase "浏览 / 搜索 / 筛选商品" as UC6
    usecase "查看商品详情" as UC7
    usecase "收藏商品" as UC8
  }
  package "审核" {
    usecase "触发商品审核" as UC9
    usecase "AI 内容审核与风险识别" as UC10
    usecase "记录审核日志" as UC11
    usecase "人工复核（通过/拒绝）" as UC12
    usecase "查询审核历史" as UC13
  }
  package "交易" {
    usecase "发起会话并沟通" as UC14
    usecase "发起交易" as UC15
    usecase "确认 / 开始 / 完成 / 取消交易" as UC16
    usecase "查看我的交易" as UC17
  }
  package "评价与信誉" {
    usecase "互评（1~5 星）" as UC18
    usecase "计算并更新信誉分" as UC19
    usecase "查看评价与信誉" as UC20
  }
  package "治理" {
    usecase "用户管理（查看）" as UC21
    usecase "分类管理" as UC22
    usecase "数据统计" as UC23
  }
}

U --> UC1
U --> UC2
U --> UC3
U --> UC4
U --> UC5
U --> UC6
U --> UC7
U --> UC8
U --> UC14
U --> UC15
U --> UC16
U --> UC17
U --> UC18
U --> UC20

A --> UC12
A --> UC13
A --> UC21
A --> UC22
A --> UC23

UC4 ..> UC9 : <<include>>
UC9 ..> UC10 : <<include>>
UC9 ..> UC11 : <<include>>
UC10 ..> UC12 : 无法确定时
UC15 ..> UC14 : <<include>>\n须为会话参与者
UC16 ..> UC19 : 完成交易后可评价
UC18 ..> UC19 : <<include>>
UC6 ..> UC7 : <<extend>>

AG --> UC10
@enduml
```

**读图要点**

1. **Agent 不是人**：画成 `<<system>>` 参与者，只连到 `AI 内容审核与风险识别` 一个用例 —— 对应代码里 `AgentAuditService` 只被 `ProductAuditService` 调用，不直接碰 `product.status`、`trade`、`review`、`user_credit`。
2. **审核是发布的一部分**：`发布商品 → include 触发审核 → include AI 审核 / 记录日志`，对应 `ProductServiceImpl.create()` 事务内调用 `ProductAuditService.audit()`。
3. **交易的入口前置条件**：`发起交易 include 发起会话`，对应 `TradeServiceImpl.create()` 强制校验 `conversationId` 且当前用户是买家、商品一致。
4. **信誉分只能由系统算**：`互评 → include 计算信誉分`，用户侧**没有**「修改信誉分」用例 —— 这是权限设计的核心体现。

---

## 二、领域类图（Class Diagram · 核心域）

```plantuml
@startuml
skinparam classAttributeIconSize 0

package "entity 实体（12 张表映射）" {
  class User {
    - id : Long
    - username : String {unique}
    - password : String <<BCrypt>>
    - role : UserRole
    - status : UserStatus
  }
  class Category {
    - id : Long
    - name : String
    - parentId : Long
    - status : CategoryStatus
  }
  class Product {
    - id : Long
    - userId : Long
    - categoryId : Long
    - title : String
    - price : BigDecimal
    - conditionLevel : ProductCondition
    - tradeMethod : TradeMethod
    - status : ProductStatus
  }
  class ProductImage { - productId : Long \n - imageUrl : String \n - sortOrder : Integer }
  class Favorite { - userId : Long \n - productId : Long }
  class Conversation { - productId : Long \n - buyerId : Long \n - sellerId : Long }
  class Message { - conversationId : Long \n - senderId : Long \n - isRead : Boolean }
  class Trade {
    - tradeNo : String {unique}
    - productId : Long
    - buyerId : Long
    - sellerId : Long
    - price : BigDecimal <<快照>>
    - status : TradeStatus
  }
  class Review { - tradeId : Long \n - reviewerId : Long \n - revieweeId : Long \n - rating : Integer }
  class UserCredit { - userId : Long \n - creditScore : Integer \n - completedTrades : Integer }
  class ProductAudit { - productId : Long \n - auditSource : AuditSource \n - auditResult : AuditResult \n - finalResult : AuditResult }
  class AgentAuditLog { - productId : Long \n - result : AuditResult \n - riskScore : Integer \n - rawOutput : String }
}

package "service 服务层" {
  interface ProductService
  interface ProductAuditService
  interface AgentAuditService
  interface TradeService
  interface ReviewService
  interface CreditService
  interface ConversationService
  interface FavoriteService
  interface AdminAuditService
  interface AdminStatsService
  interface CategoryService
  interface AuthService
  interface UserService
  interface ImageStorageService
  interface AgentAuditLogService
}

package "service.impl 实现（provider 可切换）" {
  class ProductServiceImpl
  class ProductAuditServiceImpl
  class AgentAuditServiceImpl
  class RuleEngineAuditService
  class AiAuditService
  class TradeServiceImpl
  class ReviewServiceImpl
  class CreditServiceImpl
}

User "1" -- "0..*" Product : 发布
User "1" -- "1" UserCredit : 信誉
Category "1" -- "0..*" Product : 归类
Product "1" -- "0..*" ProductImage : 图片
User "1" -- "0..*" Favorite : 收藏
Product "1" -- "0..*" Favorite : 被收藏
Product "1" -- "0..*" Conversation : 围绕
Conversation "1" -- "0..*" Message : 包含
Product "1" -- "0..*" Trade : 成交于
User "1" -- "0..*" Trade : 买入/卖出
Trade "1" -- "0..*" Review : 互评
Product "1" -- "0..*" ProductAudit : 审核记录
Product "1" -- "0..*" AgentAuditLog : Agent日志

ProductServiceImpl ..> ProductAuditService : 发布后触发
ProductAuditServiceImpl ..> AgentAuditService : 调用审核器
ProductAuditServiceImpl ..> AgentAuditLogService : 落日志
ProductAuditServiceImpl ..> AdminAuditService : 人工复核共用状态机
AgentAuditServiceImpl ..|> AgentAuditService
RuleEngineAuditService ..|> AgentAuditService : provider=rule-engine
AiAuditService ..|> AgentAuditService : provider=ai
TradeServiceImpl ..> ProductService : 联动商品状态
ReviewServiceImpl ..> CreditService : 评价后重算
@enduml
```

**读图要点**

1. **信誉分独立成 `UserCredit`**，不挂在 `User` 上 —— 避免双写不一致（`docs/接口契约.md` §6.1 有明确说明）。
2. **`AgentAuditService` 是一个接口、两个实现**：`RuleEngineAuditService`（默认，零外部依赖）与 `AiAuditService`（OpenAI 兼容），由配置 `audit.provider` 选择 —— 这是「可替换、可降级」的设计落点。
3. **`ProductAuditServiceImpl` 是编排层**：它持有商品上下文（id / 标题），负责落 `agent_audit_log`；审核器入参 `AuditInput` 不带 id（AUTH-04 设计），职责边界清晰。
4. **`TradeServiceImpl` 不改商品表以外的任何东西**，商品状态通过 `ProductStatus.isLegalTransition()` 校验后写入，状态机是单点。

---

## 三、ER 图（12 张表）

```plantuml
@startuml
hide circle
skinparam linetype ortho

entity "user 用户" as user {
  * id : BIGINT UNSIGNED <<PK>>
  --
  username : VARCHAR(50) <<UK>>
  password : VARCHAR(100) <<BCrypt>>
  nickname : VARCHAR(50)
  role : VARCHAR(20)
  status : VARCHAR(20)
  deleted : TINYINT
}

entity "category 分类" as category {
  * id : BIGINT UNSIGNED <<PK>>
  --
  name : VARCHAR(50)
  code : VARCHAR(50) <<UK>>
  parent_id : BIGINT UNSIGNED
  sort_order : INT
  status : VARCHAR(20)
}

entity "product 商品" as product {
  * id : BIGINT UNSIGNED <<PK>>
  --
  user_id : BIGINT UNSIGNED <<FK>>
  category_id : BIGINT UNSIGNED <<FK>>
  title : VARCHAR(100)
  price : DECIMAL(10,2)
  condition_level : VARCHAR(20)
  trade_method : VARCHAR(20)
  status : VARCHAR(20)
  deleted : TINYINT
}

entity "product_image 图片" as pimage {
  * id : BIGINT UNSIGNED <<PK>>
  --
  product_id : BIGINT UNSIGNED <<FK>>
  image_url : VARCHAR(255)
  sort_order : INT
}

entity "favorite 收藏" as favorite {
  * id : BIGINT UNSIGNED <<PK>>
  --
  user_id : BIGINT UNSIGNED <<FK>>
  product_id : BIGINT UNSIGNED <<FK>>
  <<UK: user_id + product_id>>
}

entity "conversation 会话" as conv {
  * id : BIGINT UNSIGNED <<PK>>
  --
  product_id : BIGINT UNSIGNED <<FK>>
  buyer_id : BIGINT UNSIGNED <<FK>>
  seller_id : BIGINT UNSIGNED <<FK>>
  last_message : VARCHAR(255)
  <<UK: product_id + buyer_id>>
}

entity "message 消息" as msg {
  * id : BIGINT UNSIGNED <<PK>>
  --
  conversation_id : BIGINT UNSIGNED <<FK>>
  sender_id : BIGINT UNSIGNED <<FK>>
  content : TEXT
  msg_type : VARCHAR(20)
  is_read : TINYINT
}

entity "trade 交易" as trade {
  * id : BIGINT UNSIGNED <<PK>>
  --
  trade_no : VARCHAR(32) <<UK>>
  product_id : BIGINT UNSIGNED <<FK>>
  buyer_id : BIGINT UNSIGNED <<FK>>
  seller_id : BIGINT UNSIGNED <<FK>>
  price : DECIMAL(10,2)
  status : VARCHAR(20)
  complete_time : DATETIME
}

entity "review 评价" as review {
  * id : BIGINT UNSIGNED <<PK>>
  --
  trade_id : BIGINT UNSIGNED <<FK>>
  product_id : BIGINT UNSIGNED <<FK>>
  reviewer_id : BIGINT UNSIGNED <<FK>>
  reviewee_id : BIGINT UNSIGNED <<FK>>
  rating : TINYINT
  <<UK: trade_id + reviewer_id>>
}

entity "user_credit 信誉" as credit {
  * id : BIGINT UNSIGNED <<PK>>
  --
  user_id : BIGINT UNSIGNED <<UK, FK>>
  credit_score : INT
  completed_trades : INT
  received_reviews : INT
}

entity "product_audit 审核记录" as paudit {
  * id : BIGINT UNSIGNED <<PK>>
  --
  product_id : BIGINT UNSIGNED <<FK>>
  user_id : BIGINT UNSIGNED <<FK>>
  audit_result : VARCHAR(20)
  audit_source : VARCHAR(10)
  final_result : VARCHAR(20)
  manual_reviewed : TINYINT
  reviewer_id : BIGINT UNSIGNED <<FK, NULL>>
}

entity "agent_audit_log Agent日志" as alog {
  * id : BIGINT UNSIGNED <<PK>>
  --
  product_id : BIGINT UNSIGNED <<FK>>
  user_id : BIGINT UNSIGNED <<FK>>
  result : VARCHAR(20)
  risk_score : INT
  risk_level : VARCHAR(10)
  raw_output : TEXT
  success : TINYINT
}

user ||--o{ product
category ||--o{ product
product ||--o{ pimage
user ||--o{ favorite
product ||--o{ favorite
product ||--o{ conv
user ||--o{ conv
conv ||--o{ msg
product ||--o{ trade
user ||--o{ trade
trade ||--o{ review
product ||--o{ review
user ||--|| credit
product ||--o{ paudit
user ||--o{ paudit
product ||--o{ alog
user ||--o{ alog
@enduml
```

**读图要点**

1. **四个唯一键是"防重复"的第一道闸**：`favorite(user_id, product_id)`、`conversation(product_id, buyer_id)`、`review(trade_id, reviewer_id)`、`trade.trade_no`。后端校验是第二道闸，二者同时存在（唯一约束兜底，业务校验给友好提示）。
2. **逻辑删除只开在 4 张表**（user / category / product / review）：关联表与流水表不做逻辑删除，否则唯一约束失效、统计口径变复杂。
3. **`product_audit` 与 `agent_audit_log` 分工**：前者存**结论 + 人工意见**（后台主查），后者存 **Agent 原始输出 + 风险细节 + 失败根因**（追"为什么这么判"）。
4. **`trade.price` 是下单快照**，卖家事后改价不影响已成交交易 —— 这是财务口径的正确性要求。
5. 端口与字符集与表结构无关，但**金额一律 `DECIMAL(10,2)`，禁 FLOAT/DOUBLE**。

---

## 四、状态机（State Machine）

### 4.1 商品状态（`ProductStatus`，10 态）

```plantuml
@startuml
[*] --> DRAFT : 存草稿
DRAFT --> PENDING_REVIEW : 提交发布
[*] --> PENDING_REVIEW : 直接发布

PENDING_REVIEW --> AI_REVIEWING : 进入审核
AI_REVIEWING --> APPROVED : PASS（低风险）
AI_REVIEWING --> REJECTED : REJECT（明确违规）
AI_REVIEWING --> MANUAL_REVIEW : 无法确定 / 调用失败

MANUAL_REVIEW --> APPROVED : 人工通过
MANUAL_REVIEW --> REJECTED : 人工拒绝

APPROVED --> ON_SALE : 进入公开市场
ON_SALE --> TRADING : 交易被接受
TRADING --> SOLD : 交易完成
TRADING --> ON_SALE : 交易取消
ON_SALE --> OFF_SHELF : 卖家下架
OFF_SHELF --> ON_SALE : 重新上架

SOLD --> [*]
REJECTED --> [*]
@enduml
```

**代码对照**：`ProductStatus.isLegalTransition(from, target)` 是唯一裁决口，`ProductAuditServiceImpl` 与 `TradeServiceImpl` 都必须过它，非法流转抛业务异常。**注意**：`APPROVED → ON_SALE` 与人工通过的写入在同一次事务内完成，因此外部永远看不到"审核通过但不在售"的中间态。

### 4.2 交易状态（`TradeStatus`，5 态）

```plantuml
@startuml
[*] --> PENDING : 买家发起（商品 ON_SALE → TRADING）
PENDING --> ACCEPTED : 卖家确认
PENDING --> CANCELLED : 任一方取消
ACCEPTED --> TRADING : 卖家开始交易
ACCEPTED --> CANCELLED : 任一方取消
TRADING --> COMPLETED : 买家/卖家确认完成（商品 → SOLD）
TRADING --> CANCELLED : 任一方取消（商品 → ON_SALE）
COMPLETED --> [*]
CANCELLED --> [*]
@enduml
```

**代码对照（`TradeServiceImpl` 实测行为）**

| 动作 | 交易状态变化 | 商品状态变化 |
|---|---|---|
| 发起 | 新建 `PENDING` | `ON_SALE → TRADING`（加行锁，保证同一商品只有一个进行中交易） |
| 确认 | `PENDING → ACCEPTED` | 不变 |
| 开始 | `ACCEPTED → TRADING` | 不变 |
| 完成 | `TRADING → COMPLETED` | `TRADING → SOLD`（同事务） |
| 取消 | `→ CANCELLED` | 若交易原为 `TRADING` 则 `TRADING → ON_SALE` |

---

## 五、时序图（Sequence Diagram）

### 5.1 发布 → AI 审核 → 落日志（含失败降级）

```plantuml
@startuml
actor 卖家
participant "ProductController" as PC
participant "ProductServiceImpl" as PS
participant "ProductAuditServiceImpl" as PAS
participant "AgentAuditService\n(rule-engine / ai)" as AS
participant "agent_audit_log" as LOG
database "product" as DB

卖家 -> PC : POST /products
PC -> PS : create(dto, 当前用户)
PS -> DB : insert product(status=PENDING_REVIEW)
PS -> PAS : audit(product)
PAS -> DB : PENDING_REVIEW → AI_REVIEWING
PAS -> AS : audit(AuditInput)
alt 审核成功
  AS --> PAS : PASS / REJECT / MANUAL_REVIEW + riskScore
  PAS -> LOG : insert(result, riskScore, reasons, raw_output, success=1)
  alt PASS
    PAS -> DB : AI_REVIEWING → APPROVED → ON_SALE
  else REJECT
    PAS -> DB : AI_REVIEWING → REJECTED（不进入公开市场）
  else 无法确定
    PAS -> DB : AI_REVIEWING → MANUAL_REVIEW
  end
else 调用异常（超时/报错）
  AS --> PAS : throw
  PAS -> LOG : insert(result=ERROR, success=0, error_message=根因)
  PAS -> DB : AI_REVIEWING → MANUAL_REVIEW（**不默认通过**）
end
PAS --> PS : 最终状态
PS --> PC : ProductVO
PC --> 卖家 : 200 + 审核状态
@enduml
```

**为什么这张图重要**：它把「AI 挂了系统不能挂」翻译成了可验证的分支 —— 失败分支的终点是 `MANUAL_REVIEW`，不是 `ON_SALE`。答辩时可直接对着这张图讲。

### 5.2 交易完成 → 互评 → 信誉重算

```plantuml
@startuml
actor 买家
actor 卖家
participant "TradeController" as TC
participant "TradeServiceImpl" as TS
participant "ReviewController" as RC
participant "ReviewServiceImpl" as RS
participant "CreditService" as CS
database "trade / product" as DB
database "review / user_credit" as DB2

买家 -> TC : POST /trades（会话参与者 + 商品在售）
TC -> TS : create()
TS -> DB : trade(PENDING) + product ON_SALE→TRADING（行锁）
卖家 -> TC : POST /trades/{id}/accept
TC -> TS : accept() → trade ACCEPTED
卖家 -> TC : POST /trades/{id}/start
TC -> TS : start() → trade TRADING
买家 -> TC : POST /trades/{id}/complete
TC -> TS : complete()
TS -> DB : trade COMPLETED + product TRADING→SOLD（同事务）

买家 -> RC : POST /reviews（rating=1）
RC -> RS : create()
RS -> DB2 : 校验：交易 COMPLETED / 非自评 / 未重复
RS -> DB2 : insert review(1★)
RS -> CS : recalculate(卖家)
CS -> DB2 : user_credit 100 → 98（1★ = −2）
卖家 -> RC : POST /reviews（rating=5）
RC -> RS : create() → insert review(5★)
RS -> CS : recalculate(买家)
CS -> DB2 : user_credit 100 → 100（+2 封顶 100）
@enduml
```

**数值口径**：5★+2 / 4★+1 / 3★0 / 2★−1 / 1★−2，区间 0~100（DB `chk_credit_score` 兜底）。P16 实测用例：买家给卖家 1★ → 卖家 100→98；卖家给买家 5★ → 买家 100（封顶不加）。

---

## 六、渲染与维护

```bash
# 方式一：在线渲染（最快）
# 把任一 @startuml ... @enduml 代码块粘到 https://www.plantuml.com/plantuml/uml/

# 方式二：本地 CLI（需 Java + plantuml.jar）
java -jar plantuml.jar -charset UTF-8 docs/UML模型.md   # 生成同目录 PNG

# 方式三：IDE 插件（VS Code: PlantUML / IntelliJ: PlantUML Integration）
```

**维护约定**：表结构、状态枚举、服务边界任一变化时，本文件必须同步 —— 与 `docs/接口契约.md` 同等对待，不允许出现「代码改了图没改」。
