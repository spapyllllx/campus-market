# 校园智能闲置物品交易与管理系统

面向高校学生的校园闲置物品交易平台，集成 **AI 商品智能审核**、**完整交易闭环**、**双向评价与信誉体系** 与 **管理员后台监管**。

当前阶段：**P17 演示优化、文档与收尾（P0~P16 全部完成，七大核心场景端到端验证通过）**

## 源代码仓库与发布标签

- **仓库地址（公开）**：<https://github.com/spapyllllx/campus-market>
- **发布标签**：
  - `v1.0-iter1` / `v1.1-iter2` / `v1.2-iter3`（三次迭代基线）
  - `v1.3-final`（最终交付：SQL 合并脚本 + 25 页答辩 PPT）
- **交付产物**：
  - 数据库脚本与初始化数据：`database/campus_market_all.sql`（15 表 + 44 分类 + 4 迁移，一键可执行）
  - 答辩材料：`docs/答辩PPT完整版/答辩PPT完整版.pptx`（25 页完整讲解版）

---

## 一、技术栈

| 层次 | 选型 | 版本 |
|---|---|---|
| 后端语言 | Java | 17.0.12 |
| 后端框架 | Spring Boot | 3.5.16 |
| 持久层 | MyBatis-Plus | 3.5.9（含 `mybatis-plus-jsqlparser` 3.5.9） |
| 数据库 | MySQL (Docker) | 8.0.46 |
| 构建工具 | Maven | 3.9.11（IDEA 内置） |
| 前端框架 | Vue 3 + Vite | 3.5.x / 6.x |
| UI / 状态 / 路由 | Element Plus / Pinia / Vue Router | 2.x / 2.x / 4.x |
| HTTP 客户端 | Axios | 1.x |
| 包管理器 | npm | 10.9.7（pnpm 在本机不可用，见第四节） |

**端口约定**

| 服务 | 端口 |
|---|---|
| 前端 dev server | 5173 |
| 后端 API | 8081（上下文 `/api`） |
| MySQL | 13481（映射到容器 3306，由 `docker/.env` 的 `MYSQL_PORT` 控制） |

> MySQL 端口变迁：3308 → 13308 → 13481。原因都是本机 Windows 动态保留端口段（`netsh excludedportrange`）把旧端口圈进去，Docker 绑定时报
> `bind: An attempt was made to access a socket in a way forbidden by its access permissions`。
> 起容器前可先查排除段：`netsh interface ipv4 show excludedportrange protocol=tcp`，若当前端口落入排除段，改 `docker/.env` 的 `MYSQL_PORT` 与 `DB_PORT`（两者必须一致）即可，无需改 compose 与代码。

---

## 二、快速开始

> ⚠️ 在本机开发请**先加载环境脚本**，它会处理三个环境陷阱（详见"四、环境说明"）：
> ```bash
> source scripts/dev-env.sh
> ```

### 0. 准备本机私有配置（首次必做）

数据库口令等敏感值**不写在代码里**，统一放在 `docker/.env`（已被 git 忽略，不会入库）：

```bash
cp docker/.env.example docker/.env
# 然后编辑 docker/.env，填入真实口令
```

`source scripts/dev-env.sh` 会自动加载并导出该文件的变量，因此后续步骤无需额外操作。
若忘记这一步，后端启动时会直接中止并提示创建方式；`docker compose` 也会明确报错，不会静默使用默认口令。

### 1. 启动数据库并建表

```bash
cd docker
docker compose up -d
```

首次启动会自动创建库 `campus_market` 与账号 `campus_app`。等待 healthcheck 通过：

```bash
docker ps --filter name=campus-market-mysql
```

然后建表并初始化基础分类（两个脚本都可重复执行，不会丢数据）：

```bash
mysql -h127.0.0.1 -P13481 -ucampus_app -p campus_market < database/schema.sql
mysql -h127.0.0.1 -P13481 -ucampus_app -p campus_market < database/init_data.sql
```

预期：12 张表 + 44 条分类（10 个一级 + 34 个二级）。

### 1.1 数据库一键自检

```bash
mysql --force -h127.0.0.1 -P13481 -ucampus_app -p campus_market < database/_probe_constraints.sql
```

该脚本故意触发全部唯一约束 / CHECK / 外键，验证它们真的生效，最后回滚不留数据。

### 2. 启动后端

```bash
cd backend
mvn spring-boot:run
```

验证：`curl http://127.0.0.1:8081/api/health` 应返回 `{"status":"UP", ...}`

### 3. 启动前端

```bash
cd frontend
npm install
npm run dev
```

访问 http://localhost:5173

> **注意用 `localhost` 而不是 `127.0.0.1`**：Vite 6 默认绑定 IPv6 回环地址（`::1`），
> `127.0.0.1:5173` 会连接失败。若必须走 IPv4，在 `vite.config.js` 的 `server` 中加 `host: '127.0.0.1'`。

---

## 三、目录结构

```
├── backend/      # Spring Boot 工程（业务逻辑 / 接口 / 权限 / Agent 服务）
├── frontend/     # Vue 3 工程（页面 / 组件 / 状态管理 / API 调用）
├── database/     # 数据库结构、初始化 SQL、迁移脚本、测试数据
│   ├── schema.sql                 # 12 张业务表建表（可重复执行）
│   ├── init_data.sql              # 基础分类初始化（可重复执行）
│   └── _probe_constraints.sql     # 约束自检探针（事务回滚，不落数据）
├── docker/       # MySQL 8 容器编排
│   ├── docker-compose.yml         # 口令一律从环境变量读取，不硬编码
│   ├── .env.example               # 本机私有配置模板（入库）
│   └── .env                       # 真实口令（已被 .gitignore 忽略，不入库）
├── docs/         # 需求 / 设计 / 接口 / 开发记录 / 测试记录
│   ├── 项目现状分析报告.md
│   ├── 开发总计划.md
│   ├── 项目纪要.md
│   └── 接口契约.md
└── scripts/      # 本机开发环境脚本
```

---

## 四、环境说明（本机踩坑记录）

在 Windows + Git Bash 环境下开发本项目，有四个必须绕开的坑，已全部封装在 `scripts/dev-env.sh` 中：

1. **Git Bash 的 PATH 缺 coreutils** → `grep / sed / dirname` 全部 `command not found`，脚本静默失败。
2. **PATH 中默认 java 是 1.8**，而 Spring Boot 3.x 要求 Java 17+。
3. **Maven 未独立安装**：只能用 IDEA 内置的 maven3，但其 `mvn` 启动脚本在含空格的路径下会被 Git Bash 路径转换破坏，报 `ClassNotFoundException`；脚本改为直接用 java 调用 `plexus-classworlds` 启动器绕过。
4. **`SERVER__PORT` 环境变量会覆盖 `server.port`**：Spring Boot 属性优先级为 *环境变量 > application.yml*，若不清除会导致后端抢占错误端口。脚本已 `unset SERVER__PORT`。
5. **前端统一使用 npm（不要用 pnpm）**：本机 pnpm 有两个硬伤 —— ① 全局 store 写入被系统拒绝
   （`Failed to write cafs ... 拒绝访问 os error 5`）；② 它用符号链接组织 `node_modules`，
   本机建 symlink 失败会**退化成空目录**，导致 `.bin` 整个缺失、`pnpm dev` 报 “vite 不是内部或外部命令”。
   npm 生成 `.cmd` shim、不依赖 symlink，实测可用。
6. **本机设置了 `http_proxy` 等代理环境变量**（`127.0.0.1:<漂移端口>`）：用 `curl` 测本机服务会拿到假的
   **502**（请求被送去代理）。测试本地服务务必 `curl --noproxy '*' http://localhost:<端口>`。
7. **口令曾经硬编码在 `docker-compose.yml` 与 `application.yml`，会随代码入库**（P2 收尾已整改）：
   现统一走 `docker/.env`（不入库）+ 环境变量插值，缺变量时 compose 与后端都会**明确报错停下**。
   整改时实测到一个反直觉行为，值得记住：**Spring Boot 默认忽略"解析不到的占位符"**——
   `${DB_PASSWORD}` 取不到值时不会报错，而是把字面量 `"${DB_PASSWORD}"` 当成口令发给 MySQL，
   日志里只留下 `Access denied ... (using password: YES)`，看起来完全像"口令填错了"。
   判据：`using password: YES` = 发了非空口令（很可能是那个字面量）；`NO` = 口令是空串。
   因此启动类里加了显式前置校验，不对的环境变量会直接中止并给出修复指引。
8. **`.env` 里的口令用单引号包住**：口令含 `!`，在交互式 Git Bash 中会被历史展开（history expansion）
   吃掉报 `event not found`；单引号可彻底避免（bash 与 docker compose 都会自动去掉引号）。
   另外 `dev-env.sh` 用 `sed 's/\r$//'` 清洗后再加载，避免文件被存成 CRLF 时口令尾部多出 `\r`
   （MySQL 只会报普通的 `Access denied`，几乎不可能联想到换行符）。

> 以上陷阱 1~4 已封装在 `scripts/dev-env.sh`，开发前先执行 `source scripts/dev-env.sh`。
> 陷阱 7 的口令配置见"二、快速开始 · 第 0 步"。

---

## 五、文档索引

| 文档 | 用途 |
|---|---|
| `docs/项目现状分析报告.md` | P0 现状扫描结论（结构、技术栈、缺口、风险） |
| `docs/开发总计划.md` | P0~P17 阶段计划、业务规则、AI 使用原则、验收标准 |
| `docs/项目纪要.md` | 滚动更新的阶段纪要（每完成一个 P 阶段必须更新） |
| `docs/接口契约.md` | 公共契约（API / 状态枚举 / Agent 输出格式 / 数据字典） |
| `docs/演示手册.md` | P17 演示分镜 + 串词（12 张主链路截图对应四十五条演示流程） |
| `docs/答辩材料.md` | P17 答辩要点（架构 / 闭环 / AI 定位 / 数据一致性 / 验收清单） |
| `docs/系统讲解终稿.md` | **整场讲解稿（定稿）**：25 条创新点 + 四视角优点 + 证据墙 + 15 条追问应答 + 8/12/15 分钟裁剪方案 |
| `docs/迭代记录.md` | **三次迭代交付台账**（P0–P17 与 09-28 界面重构的迭代映射 + 证据；课程"三次迭代"要求对着这份讲） |
| `docs/用户故事地图.md` | 47 条用户故事 + 8 段旅程的横向地图、纵向迭代切分 |
| `docs/产品Backlog.md` | 48 条可执行条目（优先级 / 迭代 / 验收标准 / 实现证据）+ 未交付待办 |
| `docs/UML模型.md` | 用例图 / 类图 / ER 图 / 商品与交易状态机 / 两条关键时序（PlantUML 源码） |
| `docs/前端视觉设计规约.md` | 设计令牌（`--cm-*`）与组件规范，新增页面必须遵守 |

> 新开对话时建议先读取 `docs/项目纪要.md` 与 `docs/接口契约.md` 恢复上下文；
> 答辩/验收前建议再读 `docs/迭代记录.md`（迭代口径）与 `docs/用户故事地图.md`（需求口径）。
> 若文档与实际代码冲突，**以代码为准**并更新文档。

---

## 六、Git 分支约定

| 分支 | 用途 |
|---|---|
| `main` | 稳定主线，仅合并已完成并通过测试的阶段成果 |
| `develop` | 日常集成分支 |
| `feature/<阶段>-<模块>` | 功能开发分支，例如 `feature/P2-user-auth` |
| `fix/<问题描述>` | 缺陷修复分支 |

**纪律**：禁止擅自执行 `git reset --hard`、`git clean`、强制覆盖、强制 push 或删除他人分支。

---

## 七、演示指引（P17 新增）

### 演示账号
- **普通用户**：现场注册（或复用既有普通账号）；密码需含大小写字母 + 数字（后端 `@Valid` 校验）。
- **管理员**：`admin`，口令来自 `docker/.env` 的 `CAMPUS_ADMIN_PASSWORD`，由 `scripts/dev-env.sh` 加载，**不入库、不写在脚本**。

### 推荐演示路径（对应总指令第四十五条）
完整闭环：**登录 → 商品广场浏览/搜索 → 商品详情（看卖家信誉）+ 收藏 → 平台内沟通 → 发起交易 → 卖家确认 → 卖家开始 → 买家完成（商品 SOLD） → 双方评价 → 信誉分更新 → 个人中心 → 管理员后台（数据统计 / Agent 审核记录 / 人工复核 / 交易管理 / 评价管理）**。
逐屏分镜与串词见 `docs/演示手册.md`（含 `scripts/e2e_p16/` 12 张主链路截图，来自 P16 全链路 E2E 19 断言全绿）。

### AI 商品审核说明
`application.yml` 当前 `provider=rule-engine`：**本地规则引擎、零外部依赖**，可完整演示 `PASS / REJECT / MANUAL_REVIEW` 与结构化输出（`result / riskScore / riskLevel / riskTypes / reasons / suggestion / agentVersion`）。若需接真实大模型，须按总指令三十一条报备（目的 / 模型 / Token / 频率 / 成本 / 超时 / 降级）并经负责人确认。

### 已知开放项（诚实告知，不影响核心业务闭环）
- 删除商品后磁盘图片文件未自动清理（孤儿图片清理小工具，列入后续增强）；
- 后台统计仅总量快照、无时间维度（演示优化再议）。
- 以上均为增强项；P0~P16 核心业务闭环已真实跑通，并通过总指令第四十四条七大场景端到端验证。
