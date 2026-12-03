# 学生实训室双向选择系统

学院实训室选组选拔的全流程线上系统：学生填平行志愿，导师面试打分并锁定名额，实训室统筹排期，学院控制时间轴与兜底调剂。

**技术栈**：Vue 3 + Element Plus + Vite 5 / Spring Boot 3.5 + MyBatis-Plus + MySQL 8 / JWT。

> 分支说明：`main` 与 `bawen` 内容一致，都是最新版。日常开发走 `bawen`，稳定后同步到 `main`，clone 默认分支即可直接使用。
> 首次部署或换机器，请直接看第 2 节「防呆版」步骤，其中第 4 步（清旧库）是最容易漏掉的一步。

---

## 1. 三端结构（四类账号，三个登录入口）

登录页分为**学生端 / 导师端 / 管理员端**三个入口，账号与入口强绑定：登录时提交 `portal`，后端校验 `users.role` 是否属于该入口，走错入口直接拒绝（403），不会串到其他端。登录成功后返回能力清单，前端按能力渲染菜单，后端按角色做二次校验。

| 登录入口 | 角色 | 工作台 | 能力 |
|---|---|---|---|
| 学生端 | `STUDENT` | 学生端 | 导师与方向、3 个平行志愿、**简历上传与 AI 优化**、**AI 面试辅导**、Offer 确认、录取结果 |
| 导师端 | `TUTOR` / `LAB_ADMIN` | **同一个工作台** | 导师可见「报考我的学生、面试打分、拟录取/递补/淘汰」；实训室管理员额外可见「本室进度、面试排期、室内调剂」 |
| 管理员端 | `SYS_ADMIN` | 管理端 | 阶段与轮次、**重置整体流程**、导师与实训室、**学生名册与批量录入**、全局看板、统筹调剂、结果导出 |

说明：
- 数据库保留 `STUDENT / TUTOR / LAB_ADMIN / SYS_ADMIN` 四种角色，**实训室负责人（`LAB_ADMIN`）与导师端合并为同一个入口**，菜单按 `caps` 渲染。
- 「实训室负责人」由管理员在 **导师与实训室 → 编辑导师 → 授予实训室负责人身份** 中切换：授予后 `users.role` 变为 `LAB_ADMIN`、`labs.leader_id` 指向本人，导师端多出「实训室事务」；撤销后回退为 `TUTOR`。每个实训室仅一位负责人，改派需先取消原负责人。
- 一个账号若同时是导师（有 `tutors` 记录）又是实训室管理员（`role=LAB_ADMIN`），登录后两套能力都开放，菜单同时出现「导师事务」与「实训室事务」。

## 2. 从远程仓库拉下来怎么跑起来（防呆版）

> 照着顺序做完就能用。每一步都给了「命令 → 预期结果」，不符合预期就停在那一步排查，别往下走。

### 第 1 步：确认本机环境

```bash
java -version     # 预期 17 或 21
mvn -v            # 预期 3.6+
node -v           # 预期 18+
mysql --version   # 预期 8.x（或本机已装 MySQL 服务并在运行）
```

四项缺一不可。`java` 版本低于 17 或高于 21 时，Lombok 注解可能不生效，编译会报「找不到 getter/setter」。

### 第 2 步：克隆代码

```bash
git clone https://github.com/fang937/system.git
cd system
git branch --show-current     # 预期：main
```

`main` 与 `bawen` 已同步为同一份最新代码，直接 clone 默认分支即可，不需要再切分支。

> 如果你的仓库副本是更早时候拉的，先 `git pull` 到最新，否则代码是旧版（学生名单会是「刘一诺」那一批）。

### 第 3 步：配置 `.env`

```bash
cp .env.example .env
```

打开 `.env`，**必须改这一项**：

```ini
MYSQL_ROOT_PASSWORD=你的MySQL密码
```

其余保持默认即可。OCR / AI 的 Key 不填也能跑通全部功能（走内置规则引擎，界面会标「规则引擎预览」），需要真实模型时再补。

扫描件简历要解析出正文的话，配一个 OCR 就够（按优先级）：

```ini
# 首选：MinerU（mineru.net），填一个令牌即可，建议
MINERU_TOKEN=sk-你的令牌

# 副选：飞桨星河 PP-StructureV3（可选，作为 MinerU 的降级）
OCR_STRUCTURE_ENDPOINT=https://paddleocr.aistudio-app.com/api/v2/ocr/jobs
OCR_STRUCTURE_API_KEY=你的令牌
OCR_STRUCTURE_AUTH_SCHEME=bearer
```

带文本层的 PDF 与 DOCX 不走 OCR，直接读正文，所以演示用的简历不配也没事。管理员端「全局看板」里还能随时切换引擎（自动 / 仅 MinerU / 仅 PP-StructureV3 / 关闭）。

验证：

```bash
grep MYSQL_ROOT_PASSWORD .env    # 预期：等号后面不是空的
```

### 第 4 步：清掉旧库 ⚠️ 最容易踩的坑

**只要这台机器以前跑过这个项目（或跑过旧版本），就必须先清库。**

原因：演示数据初始化器 `DemoDataInitializer.seedStudents()` 的判断是「`users` 表里已有学生就直接跳过」，`schema.sql` 用的也是 `CREATE TABLE IF NOT EXISTS`。所以不清库的话，代码换成最新的，登录看到的还是旧数据。

```bash
# 本地 MySQL（库名取自 .env 的 MYSQL_DATABASE，默认 lab_select_v2）
mysql -uroot -p -e "DROP DATABASE IF EXISTS lab_select_v2;"

# 用 Docker 部署的
docker compose down -v
```

**全新机器、从没跑过本项目 → 可以跳过这一步。**

### 第 5 步：启动

```bash
# Git Bash / WSL / macOS / Linux
./scripts/dev.sh

# Windows PowerShell
powershell -ExecutionPolicy Bypass -File scripts\dev.ps1
```

脚本会自动把 `.env` 里的 `MYSQL_*` 映射成后端需要的 `DB_*` 变量，并同时拉起前后端。也可以按下面「手动启动」分两个终端跑。

首次启动会自动完成：建库（`createDatabaseIfNotExist=true`）→ 建表（`schema.sql`）→ 写入演示数据（8 名学生、6 个实训室、25 位导师、8 个阶段、演示志愿）。

### 第 6 步：验证是否真的跑起来了

四项全部通过才算成功：

| 检查 | 命令 / 操作 | 预期结果 |
|---|---|---|
| ① 后端活着 | `curl http://localhost:8080/api/health` | `{"code":0,"message":"ok",...}` |
| ② 前端能开 | 浏览器打开 <http://localhost:8089> | 出现登录页，无白屏、无 404 |
| ③ 数据是新的 | `mysql -uroot -p -e "SELECT COUNT(*) FROM lab_select_v2.users WHERE role='STUDENT';"` | `38` |
| ④ 账号对得上 | 学生端登录 `2023001` / `123456` | 姓名显示 **杨泽萱**，专业 **软件工程** |

第 ③ 项如果不是 `38`，说明旧库没清干净或名册初始化未执行，回到第 4 步。

更细的核对（可选）：

```sql
SELECT COUNT(*) FROM labs;    -- 预期 6
SELECT COUNT(*) FROM tutors;  -- 预期 25
SELECT COUNT(*) FROM selection_phases;  -- 预期 16（8 类阶段 + 三轮录取与三轮展开）
```

### 第 7 步：登录三个端

见下一节「3. 演示账号」，密码统一 `123456`。

### 出问题了对照这张表

| 现象 | 原因 | 处理 |
|---|---|---|
| 登录 `2023001` 是「刘一诺」 | 旧库没清 | 回第 4 步清库后重启 |
| 导师只有 6 位、实训室 3 个 | 同上，旧版数据 | 同上 |
| 登录提示账号或密码错误 | 演示数据没写入 | 确认 `DEMO_DATA=true`，并确认 `users` 表为空后重启 |
| 页面空白 / 接口 404 | 后端没起来 | 先确认 `/api/health` 能否打开 |
| `Port 8080 was already in use` | 端口被占 | 关掉占用进程，或 `--server.port=8081` |
| `Access denied for user 'root'` | `.env` 密码不对 | 改 `MYSQL_ROOT_PASSWORD` |
| `Communications link failure` | MySQL 没启动 | 启动 `MySQL80` 服务 |
| 按钮全灰、提示「当前不在 xx 阶段」 | 阶段窗口不覆盖当前时间 | 管理端「阶段与轮次」→「立即进入」 |

更完整的排错见 `docs/启动指南.md`（含 5.1 换设备/切分支后数据仍旧的专项说明）。

### 手动启动

```bash
# 后端
cd backend && mvn spring-boot:run
# 或打包运行
mvn -DskipTests package && java -jar target/lab-select.jar

# 前端
cd frontend && npm install && npm run dev -- --port 8089
```

后端读取的环境变量：`DB_HOST / DB_PORT / DB_NAME / DB_USER / DB_PASSWORD`、`JWT_SECRET`、`DEMO_DATA`。
`scripts/dev.sh` 会把 `.env` 里的 `MYSQL_*` 映射成这套变量。

### Docker 部署

```bash
cp .env.example .env        # 填 MYSQL_ROOT_PASSWORD，按需改 WEB_PORT / API_PORT
docker compose up -d --build
docker compose ps           # 等 mysql、backend 都变成 healthy
```

访问 <http://localhost:8089>（前端 Nginx，`/api` 已反向代理到后端）。后端也单独暴露在 <http://localhost:8080>，方便调接口。

| 容器 | 镜像 | 端口 | 说明 |
|---|---|---|---|
| `labselect-mysql` | `mysql:8.0` | `${MYSQL_PORT:-3306}` | 数据持久化到命名卷 `labselect-mysql-data` |
| `labselect-backend` | 本地构建 `labselect-backend:2.0.0` | `${API_PORT:-8080}` | 多阶段构建（Maven → JRE 17），非 root 运行，带 healthcheck |
| `labselect-frontend` | 本地构建 `labselect-frontend:2.0.0` | `${WEB_PORT:-8089}` → 80 | 多阶段构建（Node 20 → Nginx），处理 SPA history 回退与静态缓存 |

启动顺序由健康检查保证：`mysql healthy → backend healthy → frontend`；后端启动时自动建库建表并写入演示数据。

常用运维：

```bash
docker compose logs -f backend     # 看后端日志
docker compose restart backend     # 改完配置重启
docker compose up -d --build       # 改代码后重建镜像
docker compose down                # 停止，数据保留
docker compose down -v             # 连数据卷一起删，下次启动重新初始化演示数据
```

注意事项：
- 构建阶段需要联网拉取 Maven / npm 依赖，`NPM_REGISTRY` 可在 `.env` 里换源。
- 宿主机 3306/8080/8089 被占用时，改 `.env` 里的三个端口即可。
- 若本机已有 MySQL 占用 3306，可把 `MYSQL_PORT` 改成 3307（容器内仍是 3306，不影响后端连接）。

### 生产部署（云服务器）

`docker-compose.prod.yml` 是面向 **2 核 2G 云服务器**的版本：只对外暴露前端端口，MySQL 与后端不开放公网，JVM / MySQL 按 2G 内存调参，简历目录挂命名卷，`env_file` 让 AI / OCR 的 Key 真正进入容器。完整步骤（swap、串行构建、`DEMO_DATA` 注意事项、备份、HTTPS）见 **`docs/服务器部署.md`**。

```bash
cp .env.example .env && vi .env          # 改密码、JWT_SECRET，WEB_PORT=80
export COMPOSE_PARALLEL_LIMIT=1
docker compose -f docker-compose.prod.yml build backend
docker compose -f docker-compose.prod.yml build frontend
docker compose -f docker-compose.prod.yml up -d
```

## 3. 演示账号

密码统一 `123456`。登录时先选对应入口，再填账号密码。

| 账号 | 姓名 | 实训室 | 职位 | 登录入口 | 权限 |
|---|---|---|---|---|---|
| `admin` | 灭建国 | — | 系统管理员 | 管理员端 | 管理端全部功能 |
| `liuguanjun` | 刘冠军 | 202 | 负责人 | 导师端 | 实训室事务 + 导师事务 |
| `wangyanhua` | 王艳华 | 202 | 讲师 | 导师端 | 导师事务 |
| `changlingling` | 常玲玲 | 202 | 讲师 | 导师端 | 导师事务 |
| `fanjiahao` | 范佳浩 | 202 | 讲师 | 导师端 | 导师事务 |
| `huguoxin` | 胡国欣 | 204 | 负责人 | 导师端 | 实训室事务 + 导师事务 |
| `wangwei` | 王伟 | 204 | 讲师 | 导师端 | 导师事务 |
| `lihuanzhen` | 李焕贞 | 204 | 讲师 | 导师端 | 导师事务 |
| `jiahaitao` | 贾海涛 | 402 | 负责人 | 导师端 | 实训室事务 + 导师事务 |
| `pingyuxuan` | 平宇轩 | 402 | 讲师 | 导师端 | 导师事务 |
| `zhangxiang` | 张翔 | 402 | 讲师 | 导师端 | 导师事务 |
| `wangxiaolong` | 王晓龙 | 402 | 讲师 | 导师端 | 导师事务 |
| `gaoxuan` | 高璇 | 404 | 负责人 | 导师端 | 实训室事务 + 导师事务 |
| `wangpengfan` | 王鹏帆 | 404 | 讲师 | 导师端 | 导师事务 |
| `zhanghuibin` | 张会斌 | 404 | 讲师 | 导师端 | 导师事务 |
| `wangfengpei` | 王凤佩 | 404 | 讲师 | 导师端 | 导师事务 |
| `xuruize` | 徐瑞泽 | 404 | 讲师 | 导师端 | 导师事务 |
| `yangzhenying` | 杨振樱 | 406 | 负责人 | 导师端 | 实训室事务 + 导师事务 |
| `daiyifan` | 代一凡 | 406 | 讲师 | 导师端 | 导师事务 |
| `maqingyu` | 马庆宇 | 406 | 讲师 | 导师端 | 导师事务 |
| `pangkaiwen` | 庞凯文 | 406 | 讲师 | 导师端 | 导师事务 |
| `dingleilei` | 丁蕾蕾 | 406 | 讲师 | 导师端 | 导师事务 |
| `wanghao` | 王浩 | 505 | 负责人 | 导师端 | 实训室事务 + 导师事务 |
| `liujialiang` | 刘嘉亮 | 505 | 讲师 | 导师端 | 导师事务 |
| `liutianmeng` | 刘天萌 | 505 | 讲师 | 导师端 | 导师事务 |
| `lina` | 李娜 | 505 | 讲师 | 导师端 | 导师事务 |
| `2023001` | 杨泽萱 | — | 学生 | 学生端 | 志愿留空，可现场演示填报 |
| `2023002` ~ `2023008` | — | — | 学生 | 学生端 | 已预填志愿 |

### 3.1 学生端测试对象（典型流程）

密码统一 `123456`，学号即登录账号。共 **38 个**：`2023001`~`2023008` 与 `2023901`~`2023930`，姓名取自 402 实训室花名册（杨泽萱、李佳欣、庞浩宇……孟庆巍）。首次启动自动写入；管理员点「重置阶段」后账号保留，志愿/Offer 等业务数据清空，可重新填报。

> 初始场景（谁已填志愿、谁收到 Offer）只在首次初始化时写入一次，点过「重置阶段」后全部归零，需要现场走流程。AI 简历相关验证可用 `2023908` / `2023919`（有结构化草稿、未上传文件），用于确认「未上传简历不能 AI 分析」的拦截。

## 4. 八个业务阶段

阶段全部落在 `selection_phases` 表，**时间窗口是唯一权威**：所有写接口第一步校验当前时间是否在窗口内，抓包直接调接口同样会被拒绝。

阶段按模块分成四段，管理端「阶段与轮次」页也按这个顺序排列：

| 模块 | 阶段 | 轮次 | 说明 |
|---|---|---|---|
| 前置 | 宣讲 / 开放日 | 全局 | 只读，介绍导师与实训室 |
| 志愿填报 | 第 1/2/3 轮填报 | 1~3 | 每轮最多 3 个平行志愿，可勾选两类调剂意愿 |
| 三轮录取 | 第一轮录取 | 1 | 本轮录取总窗口，展开后管理该轮面试与确认 |
| | 第 1 轮 面试与初选 / 拟录取确认 | 1 | 导师打分、拟录取（占名额）、递补、淘汰；学生确认/放弃 |
| | 第二轮录取 | 2 | 同上 |
| | 第 2 轮 面试与初选 / 拟录取确认 | 2 | 同上 |
| | 第三轮录取 | 3 | 同上 |
| | 第 3 轮 面试与初选 / 拟录取确认 | 3 | 同上 |
| 收尾 | 统筹调剂 / 结果公示 | 全局 | 室内 → 全院 → 人工兜底；公示与导出 |

「第N轮录取」的时间窗不是独立区间，而是该轮「面试与初选 → 拟录取确认」两段的**包络**：改录取时间会带动这两段按原比例缩放，改这两段越出窗口时录取窗口会自动扩展。志愿填报不纳入录取窗口，单独管理。

演示时可在「阶段与轮次」页对任一阶段点 **立即进入**（窗口平移到当前时间、保留时长）或 **立即结束**，用来快速走完 3→4→5→7 全流程。对某个录取批次点「立即进入」会把该轮的面试与确认整体平移，并同步切换当前轮次。需要从头再来时点 **重置阶段**：输入「重置」确认后，志愿、面试评分、Offer、排期、调剂记录与系统通知全部清空，导师名额恢复，时间轴回到「宣讲」，测试学生账号保留可重新填报。

## 5. 关键实现

| 问题 | 做法 |
|---|---|
| 时间强控 | `PhaseService.require(...)` 统一校验，异常信息带阶段名与开放时间 |
| 重置阶段 | 管理端「阶段与轮次 → 重置阶段」：清空志愿/面试/Offer/排期/调剂/通知，恢复导师名额，时间轴回到「宣讲」、轮次回到第 1 轮；需输入「重置」二次确认，不可撤销 |
| 演示数据不回流 | `demo.seed.completed` / `demo.testdata.version` 两个配置标记：首次写入后，重置或重启都不会把旧志愿/测试场景重新灌回 |
| 名额防超卖 | `UPDATE tutors SET remaining_quota = remaining_quota - 1 WHERE id = ? AND remaining_quota > 0`，受影响行数必须为 1 |
| 超时自动递补 | 定时任务每 30 秒扫描到期 `confirm_status=0` 的 Offer：置超时 → 释放名额 → 顺位最小递补转拟录取 → 发通知 |
| 递补全流程可见 | 递补（`offer_status=2`）与待确认拟录取（`offer_status=1 且 confirm_status=0`）都还没有 `applications.final_tutor_id`，原先只有学生端能看到。现在管理员「学生名册」新增「待定」状态与递补导师/顺位，导师端「本室招生进度」「我的录取」「学生去向」的拟录取/递补计数改为**跨轮累计**，管理员看板同步改为全流程累计，三端口径一致 |
| 递补兜底 | 递补只在名额占满时才有意义。确认阶段结束的轮次若仍有空名额，定时任务 / 切轮 / 立即结束阶段都会按顺位把递补转正（窗口已关则自动确认），并在录取名单标注「递补录取」；否则学生卡在「递补」既不算录取，又被拦在下一轮填报之外 |
| 修改密码（三端） | `POST /api/auth/password`：原密码校验 → 新密码不得与原密码相同（BCrypt 比对）→ 强度校验（8~32 位、大写/小写/数字/符号至少 3 类、不含空格、不得等于账号）。前端在提交前实时显示强度条与逐条规则，后端同一套 `PasswordPolicy` 兜底 |
| 单 Offer 自动确认 | 确认阶段内，只收到 1 个待确认 Offer 的学生由定时任务自动确认 |
| 一人一轮一个 Offer | 确认时作废同轮其他 Offer 并释放名额、触发递补 |
| 三级调剂 | `AdjustService`：按 `priority_score` 降序，先匹配填报过的实训室，再全院，最后人工；室内调剂每轮面试阶段即可执行，全院与人工兜底仅在统筹调剂阶段 |
| 调剂意愿 | 两项调剂都不服从的学生**不参与自动调剂**，只计入 `manualPending` 留在调剂池，由管理员人工约谈分配；管理端用「需人工 / 可自动」标签区分 |
| 双选时间轴 | `SelectionTimeline` 组件读 `/api/meta/phase`，管理端完整版（可改时间）、学生端与教师端紧凑版共用同一份阶段数据；顶栏常驻阶段条支持**多个阶段并行**，逐个显示剩余时间，**剩余不足 1 小时转红**（白底红字 + 警示图标），窄屏可横向滑动 |
| 简历技能标签 | `ResumeTagService` 按 8 类词表从简历正文抽标签（长词优先、区间不重叠，兼容 `SpringBoot` 无空格写法），学生端「我的简历」与教师端初评共用，不依赖大模型 |
| 分端登录 | `POST /api/auth/login` 携带 `portal`（`STUDENT` / `TUTOR` / `ADMIN`），与 `users.role` 不匹配返回 403；成功返回 `{token, user:{role, caps, labId, tutorId}, phase}` |
| AI 能力 | 六类能力走 `AiGateway` 单一接入点，**支持多通道（多把 Key）**：某个通道额度耗尽自动切换下一个，全部耗尽时前端显示红色提示，管理端「全局看板 → AI 通道」可查看状态并手动切换；未配置 Key 时自动回落内置规则引擎（结构一致）。评分标准落在 `score_rubrics`，教师分身身份落在 `ai_personas`。学生端另有 **AI 优化简历**（需先上传 PDF / DOCX 简历；结构化草稿逐栏对照改写、一键应用、可编辑保存）与 **AI 面试辅导**（自我介绍 / 常见问题 / 岗位方向三环节出题、作答、评分反馈）；**未上传简历的学生无法使用「AI 实训室推荐」**（不给契合度评分：前端隐藏入口并提示去上传，后端 400 兜底）。导师端 **AI 初评**同样要求简历已上传且正文可解析（前端禁用 + 后端 400，手工打分不受影响）；导师可在「我的 AI 分身 → 学生咨询」查看学生与分身的会话，并以**真人老师**身份回复，消息明确标注 AI / 真人。详见 `docs/AI集成说明.md` |
| 简历存储 | 学生上传 PDF/DOC/DOCX（≤10MB），落盘 `backend/uploads/resumes`（已 gitignore），元数据存 `student_resumes`；下载走鉴权接口，导师仅能查看报考自己的学生。**AI 初评的前置条件是学生已上传简历且正文可解析**：无 `student_resumes` 记录返回 400；已上传但解析不出正文（空文件、扫描件未配 OCR）同样返回 400，不再按档案猜测。初评会先抽 PDF 文本层，扫描件走 **PP-StructureV3** 文档解析（`OCR_STRUCTURE_ENDPOINT`，返回结构化 Markdown），失败再降级普通 OCR；正文缓存在 `resume_texts`，重新上传即失效 |

## 6. 目录结构

```
system/
├── docker-compose.yml               # 三个容器：mysql / backend / frontend
├── .env.example                     # 端口、数据库密码、演示开关
├── backend/
│   ├── Dockerfile                   # 多阶段构建（Maven → JRE 17，非 root 运行）
│   └── src/main/
│       ├── java/com/hbsd/labselect/
│       │   ├── common/              R、异常、JWT、鉴权拦截器、@RequireRole
│       │   ├── config/              Web / Jackson / Password 配置
│       │   ├── entity/              数据表对应实体
│       │   ├── mapper/              MyBatis-Plus Mapper（含名额原子扣减 SQL）
│       │   ├── service/             Phase / Auth / Student / Workbench / Offer / Adjust / Admin / Resume
│       │   ├── ai/                  AiService、多通道网关、ResumeTagService（简历技能标签）
│       │   ├── ocr/                 文本层 / PP-StructureV3 / 普通 OCR 兜底
│       │   ├── controller/          Auth / Meta / Student / Workbench / Admin / Notification / Message / Ai
│       │   ├── scheduler/           Offer 超时与自动确认
│       │   └── init/                演示数据初始化、学生测试对象与典型场景
│       └── resources/schema.sql     建表脚本（含简历草稿与面试练习记录）
├── frontend/
│   ├── Dockerfile                   # Node 20 构建 → Nginx 托管
│   ├── nginx.conf                   # SPA history 回退 + /api 反向代理
│   └── src/
│       ├── layout/                  MainLayout（按 caps 渲染菜单 + 当前阶段徽章）
│       ├── components/              SelectionTimeline（三端时间轴）、AiAvatarDrawer（分身/留言）、CoachFeedback（面试反馈）
│       ├── views/student/           导师与方向、我的志愿、我的简历、AI 优化简历、AI 面试辅导、我的 Offer、录取结果
│       ├── views/workbench/         报考我的学生、我的录取、排期、本室进度、室内调剂、私信
│       ├── views/admin/             全局看板、阶段与轮次、导师与实训室、统筹调剂、公示
│       ├── api/ router/ stores/ utils/
│       └── styles/
├── docs/启动指南.md
├── docs/AI集成说明.md
└── 需求文档.md
```

## 7. 接口一览（简）

```
POST /api/auth/login                      分端登录（portal：STUDENT / TUTOR / ADMIN）
POST /api/auth/password                   修改密码（三端共用：原密码 + 强度校验，不得与原密码相同）
GET  /api/meta/phase|tutors|labs          阶段与公开信息

GET  /api/student/tutors|application|offers|result
PUT  /api/student/application             提交/修改平行志愿
POST /api/student/offers/{id}/confirm     确认 Offer
POST /api/student/offers/{id}/decline     放弃 Offer

GET/POST/DELETE /api/student/resume       简历元数据 / 上传（PDF·DOC·DOCX ≤10MB）/ 删除
GET/PUT /api/student/resume/draft         结构化简历草稿：读取 / 保存（栏目、目标岗位、关键词、侧重点）
POST /api/student/resume/draft/import     从已上传简历正文按栏目导入草稿
GET  /api/student/resume/file             本人下载（鉴权，不暴露静态路径）

GET  /api/workbench/applicants|offers|overview
POST /api/workbench/applicants/{id}/score       录入成绩
POST /api/workbench/applicants/{id}/decision    拟录取/递补/淘汰
GET  /api/workbench/applicants/{id}/resume      查看该学生简历（需是其志愿导师）
GET/POST/PUT/DELETE /api/workbench/schedules    面试排期（室管）
GET  /api/workbench/lab/progress|students|pool|vacancies
POST /api/workbench/lab/adjust                  室内调剂

GET  /api/admin/overview|phases|tutors|labs|students|results
POST /api/admin/students                        录入学生（账号=学号，初始密码 123456）
PUT  /api/admin/students/{id}                   修改学生信息
POST /api/admin/students/batch                  批量录入，逐条返回成功/失败原因
POST /api/admin/phases/reset                    重置整体流程到「宣讲」，清空志愿/面试/Offer 等
PUT  /api/admin/phases/{id}                     改时间窗口
POST /api/admin/phases/{id}/jump|close          立即进入 / 立即结束
POST /api/admin/rounds/{round}                  切换当前轮次
POST /api/admin/adjust/run|manual               自动 / 人工调剂
GET  /api/admin/results/export                  导出 Excel

# AI（未配置 Key 时为规则引擎占位，结构一致）
GET  /api/ai/rubric                             评分标准（维度/权重/锚点）
POST /api/ai/interview-tips                     学生：面试技巧分析
POST /api/ai/resume-optimize                    学生：AI 优化简历（逐栏原文/建议对照）
POST /api/ai/interview-coach/question           学生：AI 面试辅导出题（自我介绍 / 常见问题 / 岗位方向）
POST /api/ai/interview-coach/feedback           学生：提交作答，返回评分维度与改进建议
GET  /api/ai/interview-coach/history            学生：最近 10 次练习记录（仅本人）
GET  /api/ai/recommendations                    学生：实训室推荐
GET  /api/ai/avatars                            学生：导师分身列表
POST /api/ai/avatars/{tutorId}/chat             学生：向分身提问
POST /api/ai/resume-review                      导师：简历初评 + 评分建议
POST /api/workbench/applicants/{id}/scores      导师：保存多维评分（折算总分）
GET/PUT /api/ai/my-avatar                       导师：自己分身的接入状态 / 身份设定
POST /api/ai/my-avatar/chat                     导师：用自己的分身试聊
GET/PUT /api/ai/personas/{tutorId}              管理员：分身身份设定
```

## 8. 注意

- 生产部署前：`JWT_SECRET` 换成 32 位以上随机串、`DEMO_DATA=false`、数据库改用独立业务账号。
- 演示数据的阶段窗口以「首次启动当天」为基准生成；跨天后窗口不会自动平移，可在管理端调整或重置演示库。
- `selection_phases` 的 `(code, round_no)` 唯一；全局阶段的 `round_no` 为 `NULL`。
