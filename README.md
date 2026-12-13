# ContiNew Admin 工程实训

本项目包含人脸活体登录、私人资料管理、RAG 问答和 GraphRAG 图谱问答。后端在 `continew-admin`，前端在 `continew-admin-ui`。

## 第二阶段统一启动

Windows 本地双实例演示使用 [统一部署说明](deploy/windows/README.md)。首次先准备本机依赖并执行 `.\Team.cmd doctor`，核对仓库外的配置。日常双击 [Team.cmd](Team.cmd) 启动，访问 [本机工作台](http://127.0.0.1:29881/)，双击 [Stop-Team.cmd](Stop-Team.cmd) 停止。也可执行 `.\Team.cmd status` 查看健康状态。

本模式包含 MySQL 主从、Redis、RabbitMQ、两个 Spring Boot 后端、独立向量索引服务、Neo4j 和 Nginx。两个实例均可处理图谱任务。人脸识别可选。数据目录与旧版单实例、Docker 和验收环境互相独立。下文的 Start-Team.ps1 仍用于单实例开发。

## Windows 环境

安装以下依赖。主流程适用于 Windows x64，数据库也在 Windows 原生运行。

| 依赖 | 用途与版本 |
| --- | --- |
| Git、PowerShell 7 | 下载源码和执行项目脚本。本机使用 Git 2.55 和 PowerShell 7.6。[Git 安装](https://git-scm.com/install/windows) · [PowerShell 安装](https://learn.microsoft.com/powershell/scripting/install/install-powershell-on-windows) |
| JDK 21 x64 | Java 后端和 Neo4j。本机使用 JDK 21.0.7。设置 `JAVA_HOME` 并将 `%JAVA_HOME%\bin` 加入 `Path`。仓库的 Maven Wrapper 会下载 Maven 3.9.16。[JDK 下载](https://adoptium.net/temurin/releases/?version=21) |
| Node.js 24 LTS、pnpm 9.3.0 | Vue 前端。本机使用 Node.js 24.18.0。执行 `npm install -g pnpm@9.3.0` 安装 pnpm。[Node.js 下载](https://nodejs.org/en/download) |
| MySQL Community Server 8.0 | 保存账号、元数据和私有资料，本机版本为 8.0.46。[MySQL 版本归档](https://downloads.mysql.com/archives/community/) |
| 带密码的 Redis | 保存验证码、会话、限流计数和活体临时状态。本机使用 Redis 8.10.3 的社区 Windows 构建。[Windows 构建发布页](https://github.com/redis-windows/redis-windows/releases) |
| Python x64 | 人脸、向量索引和图谱。新建环境可选 Python 3.11，本机既有服务虚拟环境为 3.9.13。保留 Windows 的 `py` 启动器。[Python 下载](https://www.python.org/downloads/windows/) |
| C++ Build Tools、Windows SDK | InsightFace 从源码构建时使用。选择「使用 C++ 的桌面开发」。[Microsoft 下载](https://visualstudio.microsoft.com/downloads/) |
| Ollama for Windows | 本地问答与向量模型服务。本机使用 0.40.15。[Ollama 下载](https://ollama.com/download/windows) |
| Neo4j Community 5.26.0 | GraphRAG 图数据库，首次使用 `-Graph` 时脚本下载并校验 Windows 安装包。[Neo4j 初始化脚本](Setup-Graph.ps1) |
| Chrome 或 Edge、摄像头 | 浏览器访问本机系统并允许摄像头，用于录入和刷脸登录。 |

前端用 `pnpm install --frozen-lockfile` 安装依赖。启动脚本为人脸和问答分别创建 Python 虚拟环境。[前端依赖锁文件](continew-admin-ui/pnpm-lock.yaml) · [人脸 Python 依赖](continew-admin/training-face/ciao_requirements.txt) · [RAG 与 GraphRAG Python 依赖](continew-admin/training-rag/requirements.txt)

### 本地模型

| 模型 | 用途及获取方式 |
| --- | --- |
| InsightFace `buffalo_l` | 检测、姿态估计、512 维人脸特征。服务首次启动下载，解压后本机约 325 MiB，位于 `local-runtime/face-ciao/models/buffalo_l`。 |
| `nomic-embed-text` | 生成 768 维文档和图谱实体向量。通过 `ollama pull nomic-embed-text` 下载，本机约 274 MB。 |
| `qwen2.5:3b` | 本地问答和图谱关系抽取。通过 `ollama pull qwen2.5:3b` 下载，本机约 1.93 GB。 |

通过 `-Rag` 或 `-Graph` 启动时会拉取两个 Ollama 模型。要把模型放到 D 盘，可在启动 Ollama 进程前设置 `$env:OLLAMA_MODELS = 'D:\OllamaModels'`。源码仓库包含虚构演示文件和下载配置，模型权重、本机数据库、真实资料、密码和人脸模板由各自电脑保管。首次安装需访问 Maven Central、npm、PyPI、Neo4j 下载站、InsightFace 模型源和 Ollama 模型库。

## 使用 Windows 原生数据库

安装并启动本机 MySQL 8.0 与带密码的 Redis。新建库时用 MySQL 管理账号执行下面的 SQL，替换密码占位符。Liquibase 会在首次启动时建表。

```sql
CREATE DATABASE IF NOT EXISTS continew_admin CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;
CREATE USER 'training'@'127.0.0.1' IDENTIFIED BY '<MySQL 应用账号密码>';
GRANT ALL PRIVILEGES ON continew_admin.* TO 'training'@'127.0.0.1';
```

使用 Redis 社区 Windows ZIP 版时，可在程序目录创建 `redis-local.conf`，替换密码后运行 `redis-server.exe redis-local.conf`。

```conf
bind 127.0.0.1
port 6379
requirepass "<Redis 密码>"
```

## 首次启动全部功能

在 PowerShell 7 中克隆项目，核对工具版本。数据库端口填写实际监听值。本机演示数据使用的端口是 MySQL `13306` 和 Redis `16379`。

```powershell
git clone https://github.com/xiaoxu-mygoing/continew-engineering-training.git
Set-Location .\continew-engineering-training

java -version
node --version
pnpm --version
$python = (py -3.11 -X utf8 -c "import sys; print(sys.executable)").Trim()
& $python --version

$env:DB_HOST = '127.0.0.1'
$env:DB_NAME = 'continew_admin'
$env:DB_USER = 'training'
$env:DB_PORT = '3306'
$env:DB_PWD = Read-Host 'MySQL 应用账号密码' -MaskInput
$env:REDIS_HOST = '127.0.0.1'
$env:REDIS_PORT = '6379'
$env:REDIS_PWD = Read-Host 'Redis 密码' -MaskInput
```

启动 Ollama，运行 `ollama list` 确认能连接服务。命令行安装可在另一终端运行 `ollama serve`。然后回到项目终端执行以下命令。

```powershell
pwsh -NoProfile -ExecutionPolicy Bypass -File .\Start-Team.ps1 -Native -Face -Rag -Graph -Python $python
```

`-Python` 可填所选 64 位 `python.exe` 的绝对路径，用于创建虚拟环境。已有虚拟环境继续沿用自己的解释器。`-Face` 准备人脸服务，`-Rag` 准备资料问答，`-Graph` 额外准备 Neo4j。终端显示 `Ready` 后打开 [实训工作台](http://localhost:5173/)。首次启动人脸服务时可访问 `http://127.0.0.1:18100/health`，等 `ready` 为 `true` 再录入。

全新数据库的本地初始管理员为 `admin`，初始密码是 `admin123`，请在首次登录后修改。成员分别在自己的库里建演示账号并录入人脸。旧模型的特征需要重新录入。双账号联调可用 Chrome 登录 A、Edge 登录 B，两个浏览器都访问 `5173`。

### 后续启动和升级

- 已初始化全部功能时，启动 MySQL、Redis 和 Ollama，在当前终端配置数据库变量，然后运行 `pwsh -NoProfile -ExecutionPolicy Bypass -File .\Start-Team.ps1 -Native`。脚本复用虚拟环境和本机数据。
- 升级时，在 `main` 分支执行 `git pull --ff-only`。关闭本项目的 Java、Vite 和人脸服务进程，再用 `-Native -Build` 运行启动脚本。Liquibase 会自动应用数据库迁移。Python 清单有更新时，按首次启动命令加上对应功能参数安装新依赖。
- Docker Desktop 可用于承载数据库。去掉 `-Native` 后，Compose 启动 MySQL 8.0 和 Redis 7 容器，映射到宿主机的 `13306` 和 `16379`。[数据库 Compose 配置](compose.yaml)
- Dify 用于课程加分演示，模板可导入 Dify 工作室测试分支。[工作流模板](任务2演示资料/Dify问答分支演示.yml)

### 端口与排查

| 端口 | 服务 |
| --- | --- |
| `5173`、`8000` | Vite 前端和 Java 后端。Vite 将 `/dev-api` 转发到后端。 |
| `18100` | InsightFace，访问 `/health` 检查模型状态。 |
| `11434` | Ollama 本地模型服务。 |
| `7474`、`7687` | Neo4j HTTP 和 Bolt。 |
| `3306`、`6379` | Windows MySQL 和 Redis 的常用端口，按实际端口配置。 |

启动失败时先查看 `local-runtime/backend-errors.log`、`local-runtime/frontend-errors.log`、`local-runtime/face-ciao/service-errors.log` 和 `local-runtime/neo4j/start-errors.log`。端口冲突时可用 `Get-NetTCPConnection -State Listen -LocalPort 5173,8000,18100` 查进程。

## 第二阶段普通 RAG 服务部署

主应用和普通 RAG 服务使用同一个胖 JAR，分别启动。主应用保存文档和待发任务并投递 RabbitMQ，独立服务构建、读取和清理向量文件。普通 RAG 仍从实训工作台进入。

### Docker Compose

从仓库根目录运行以下命令。四个环境变量由小组各自设置，Broker 密码使用字母和数字，以便放入 AMQP URI。

- `DB_PWD` 和 `REDIS_PWD` 用于本套数据库。
- `TRAINING_RAG_BROKER_PASSWORD` 用于 RabbitMQ 的 `training` 用户。
- `TRAINING_RAG_SERVICE_KEY` 是主应用、RAG 服务与内部 SOAP 客户端间共用的随机值。

```powershell
Push-Location continew-admin
.\mvnw.cmd verify -Pfat-jar '-Dmaven.jar.forceCreation=true'
Pop-Location
docker compose -f compose.yaml -f compose.rag.yaml --profile model up -d --build
docker compose -f compose.yaml -f compose.rag.yaml exec ollama ollama pull nomic-embed-text
docker compose -f compose.yaml -f compose.rag.yaml exec ollama ollama pull qwen2.5:3b
```

复用可从容器访问的 Ollama 时，将 `TRAINING_RAG_OLLAMA_URL` 设为对应地址，启动命令省略 `--profile model`。在本机运行前端，打开 `http://localhost:5173`，前端开发代理连接 `127.0.0.1:8000`。Compose 使用独立的数据库和索引卷进行普通 RAG 教学演示。一期人脸和 GraphRAG 可用下方原生方式继续联调。

### Windows 原生运行

启动可用的 RabbitMQ 并设置 `TRAINING_RAG_BROKER_URI`，例如使用本机 AMQP 用户和专用队列。主应用与 RAG 进程使用相同的 `TRAINING_RAG_BROKER_URI`、`TRAINING_RAG_QUEUE` 和 `TRAINING_RAG_SERVICE_KEY`。主应用设置 `TRAINING_RAG_ASYNC=true`、`TRAINING_RAG_SERVICE_URL=http://127.0.0.1:18110`，再用上文的原生启动流程完成数据库迁移。

另开一个终端，用相同的 `DB_USER`、`DB_PWD` 并设置 `TRAINING_RAG_DB_URL` 为对应 JDBC 地址。将 `TRAINING_RAG_HOME` 指到普通 RAG 的数据目录，`TRAINING_RAG_PYTHON` 指到已装 RAG 依赖的 Python，`TRAINING_RAG_WORKER` 指到 `continew-admin/training-rag/worker.py` 后启动独立服务。

```powershell
java '-Djava.rmi.server.hostname=127.0.0.1' -jar continew-admin/continew-server/target/continew-admin.jar --training-rag-worker
```

Windows 原生运行可直接沿用一期索引目录。切换时先停旧后端，再启用新模式。同一索引目录只启动一个独立 RAG 服务。切回一期时先停独立服务，再取消 `TRAINING_RAG_ASYNC` 并用同一数据目录启动主应用；待处理文档会由一期轮询继续处理。

### 验收 SOAP 和 RMI

上传一份 TXT，在资料创建响应或工作台 API 中取得文档 ID。任务 ID 为 `<文档ID>:<版本号>`，首次上传版本为 1。下方请求的环境变量为自己的服务凭据。

SOAP 返回的 `queued`、`sent`、`running`、`ready` 和 `failed` 依次对应待投递、已投递、处理中、就绪和失败。工作台将前三种状态显示为待处理。暂停 RabbitMQ 后仍可上传资料，恢复代理后待发消息会自动投递。

```powershell
$headers = @{ 'X-Training-Rag-Key' = $env:TRAINING_RAG_SERVICE_KEY }
Invoke-WebRequest 'http://127.0.0.1:18110/services/training-rag.wsdl' -Headers $headers
$jobId = '<文档ID>:1'
$body = '<s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/" xmlns:r="urn:continew:training:rag"><s:Body><r:GetIndexJobRequest><r:jobId>' + $jobId + '</r:jobId></r:GetIndexJobRequest></s:Body></s:Envelope>'
Invoke-WebRequest 'http://127.0.0.1:18110/services/' -Method Post -Headers $headers -ContentType 'text/xml' -Body $body
java -jar continew-admin/continew-server/target/continew-admin.jar --training-rag-stats 127.0.0.1 18122
```

容器部署时，在独立 JVM 中执行 RMI 客户端。RMI 只监听容器回环地址。

```powershell
docker compose -f compose.yaml -f compose.rag.yaml exec training-rag java -jar /app/continew-admin.jar --training-rag-stats 127.0.0.1 18122
```

## 第二阶段 MySQL 读写分离

`DB_HOST`、`DB_PORT`、`DB_USER` 和 `DB_PWD` 继续连接主库。让两台 MySQL 8.0 实例使用不同的 `server-id`，启用二进制日志、`gtid_mode=ON` 和 `enforce_gtid_consistency=ON`。在从库启用 `super_read_only=ON`，用独立复制账号和 `SOURCE_AUTO_POSITION=1` 配置复制。已有主库先用包含 GTID 位置的一致备份初始化从库。确认 `SHOW REPLICA STATUS` 的 I/O 和 SQL 线程均运行，再连接应用。[MySQL GTID 复制配置](https://dev.mysql.com/doc/refman/8.0/en/replication-gtids-howto.html)

待 Liquibase 建好表，在主库创建专用读账号，只授予部署库中 `training_document` 的 `SELECT` 权限，等账号和授权复制到从库。启动主应用时配置以下环境变量。

| 变量 | 值 |
| --- | --- |
| `TRAINING_READ_REPLICA_URL` | 从库 JDBC URL，例如 `jdbc:mysql://replica.internal:3306/continew_admin?sslMode=VERIFY_IDENTITY` |
| `TRAINING_READ_REPLICA_USERNAME` | 专用读账号 |
| `TRAINING_READ_REPLICA_PASSWORD` | 该账号的密码，由运行环境注入 |

启用后，「我的资料」统计在 Redis 未命中时检查主库已提交的 GTID。若只读从库已执行全部 GTID，数量和体积的聚合查询交给从库。若从库落后或不可用，本次聚合直接回到主库。上传、替换、删除、权限校验、正文与索引任务均使用主库。`TRAINING_READ_REPLICA_URL` 留空即沿用单库模式。Compose 将这些可选变量传给 `training-api`，JDBC 地址应从容器内可访问。[实训工作台验收](continew-admin/docs/manual/training.mdx#资料统计读写分离验收)

## 第二阶段 Nginx 负载均衡

在普通 RAG 的 Compose 启动命令里加上 `--profile balance`。该配置会启动第二个主应用实例和 Nginx。两个实例共用 MySQL、Redis、RabbitMQ 和独立的 RAG 服务，前端开发模式可以把 API 和 WebSocket 指向同一个 Nginx 入口。

```powershell
docker compose -f compose.yaml -f compose.rag.yaml --profile balance --profile model up -d --build
$env:VITE_API_BASE_URL='http://127.0.0.1:18080'
$env:VITE_API_WS_URL='ws://127.0.0.1:18080'
cd continew-admin-ui
pnpm dev
```

已配置外部 Ollama 时，可以沿用普通 RAG 的设置并省略 `--profile model`。Nginx 的 `training_api` 默认轮询。可在该 `upstream` 中加入一行 `least_conn;` 或 `ip_hash;`，然后从仓库根目录重新创建 Nginx 容器以切换算法。[Nginx 配置](deploy/nginx/nginx.conf) · [负载均衡算法说明](https://nginx.org/en/docs/http/load_balancing.html)

```powershell
docker compose -f compose.yaml -f compose.rag.yaml --profile balance up -d --no-deps --force-recreate nginx
docker compose -f compose.yaml -f compose.rag.yaml exec nginx cat /var/log/nginx/training-access.log
```

用两个普通账号访问「我的资料」，从访问日志核对 `$upstream_addr`。轮询应命中两个实例。最少连接可在一个实例上保持 WebSocket 连接后继续发起短请求，观察这些请求走另一实例。IP 哈希下，同一来源 IP 的重复请求应命中同一实例。轮询时停止 `training-api-secondary`，核对现有会话仍能查看资料，再启动该实例并核对它重新参与分流。[实训工作台](continew-admin/docs/manual/training.mdx)

## 第三部分 · UI 优化

登录工程实训工作台，点击「实时看板」。看板展示当前账号的资料总量、占用空间、RAG 与 GraphRAG 索引状态和文件类型。页面首次读取后接收 WebSocket 更新，断线时定时请求同一份聚合数据。Excel 导出通过 Apache POI 生成，仅包含统计数值。Jackson 用于序列化更新，导出成功日志通过现有 Log4j2 API 与 SLF4J 桥接记录。[看板使用与验收](continew-admin/docs/manual/training.mdx#实时资料看板)

Nginx 的 `18081` 端口提供生产构建后的页面。默认生产构建经当前站点的 `/api` 和 `/websocket` 访问后端。若曾在终端临时设置过 `VITE_API_BASE_URL` 或 `VITE_API_WS_URL`，请核对它们是否仍适用于当前站点。在仓库根目录沿用前文的 Compose 环境变量并启动 `balance` 配置。

```powershell
Push-Location continew-admin-ui
pnpm build
Pop-Location
docker compose -f compose.yaml -f compose.rag.yaml --profile balance --profile model up -d --build
```

用 `docker compose -f compose.yaml -f compose.rag.yaml --profile balance ps` 查看实例状态。两个 API 实例都能成功返回站点配置后，Compose 才启动 Nginx。独立索引服务单独检查带内部凭据的 SOAP 服务描述，模型可用性与消息消费需要再用一次上传和问答验证。

打开 `http://127.0.0.1:18081`。静态页面和脚本启用 gzip，资料看板的聚合 JSON 单独启用 gzip。看板脚本在点击入口后才加载。若部署地址变化，请设置允许的登录续签 Origin。[Nginx 配置](deploy/nginx/nginx.conf)

## 第四部分 · 智能运维

Nginx 的 `training-timing.log` 记录请求编号、响应状态、网关总耗时和各次上游连接、首字节及响应耗时。日志记录 URI 路径，省略查询参数及请求头。响应头 `X-Request-Id` 可以定位单次事件。看板聚合耗时达到 250 毫秒时，应用通过 Log4j2 API 记录同一请求编号和聚合耗时。

在启动了 `balance` 配置的部署目录执行以下命令，查看看板的 P95、慢请求、5xx 和上游重试。需要追查单次记录时，追加 `--request-id` 与响应头里的编号。

```powershell
docker compose -f compose.yaml -f compose.rag.yaml exec -T nginx cat /var/log/nginx/training-timing.log | py -3 deploy/nginx/analyze_timing.py - --path /api/training/dashboard
```

Liquibase 会为看板聚合安装覆盖索引。MySQL 可对看板统计 SQL 执行 `EXPLAIN ANALYZE`，查看执行计划是否使用 `idx_training_document_dashboard`。分析长连接时，网关状态为 `101` 的耗时按连接持续时间解释，工具会将这类记录排除在 HTTP 延迟分位数之外。

## 验收说明

- [人脸活体验收](人脸活体检测验收.md)
- [私人资料与 RAG 说明](任务2演示资料/资料问答使用说明.md)
- [GraphRAG 与知识图谱验收](任务3图谱问答验收.md)

## 三人协作

每人从 main 新建自己的功能分支，例如 `git switch -c feature/face-login`。提交后推送分支，在 GitHub 发起 Pull Request 合并。仓库所有者在 Settings → Collaborators 邀请组员后，两人即可直接推送各自的分支。具体分工见[三人并行开发计划](阶段2三人并行开发计划.md)。

本项目基于 [ContiNew Admin](https://github.com/continew-org/continew-admin) 和 [ContiNew Admin UI](https://github.com/continew-org/continew-admin-ui)，许可证保留在各自目录。
