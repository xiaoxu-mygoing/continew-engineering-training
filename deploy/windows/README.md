# 第二阶段本机双实例部署

适用于 Windows 10/11、本地演示和组员联调。只绑定本机回环地址。数据库、图谱、模型、密钥和日志保存在仓库外。没有云端操作。

## 已配置的电脑

在仓库根目录双击 `Team.cmd`，看到 `Ready` 后访问 [工程实训工作台](http://127.0.0.1:29881/)。双击 `Stop-Team.cmd` 关闭本套服务。关掉启动窗口不会关掉服务。无需更改 PowerShell 的脚本执行策略。

也可以在仓库根目录的 PowerShell 运行以下命令。

| 命令 | 行为 |
|---|---|
| `.\Team.cmd doctor` | 检查本机程序、模型目录、Python 包和冷启动端口 |
| `.\Team.cmd start` | 启动并探测服务。已有整套实例时只检查，单个 API 异常退出后可补启 |
| `.\Team.cmd status` | 显示本套 PID、端口、探测结果，未全部就绪时退出码为 1 |
| `.\Team.cmd stop` | 停止本套服务，保留数据库、用户、上传文件、图谱和向量索引 |
| `.\Team.cmd restart` | 停止后再启动，沿用当前构建产物 |
| `.\Team.cmd build` | 停机后执行后端 verify 和前端 lint、typecheck、build |

首次缺少 JAR 或前端 dist 时，start 会构建。更新代码后按 stop、build、start 的顺序操作。启动时把 JAR 复制到独立目录，避免锁定 Maven 构建输出。首次启动可能耗时数分钟，等 Ready 后再登录。新库使用 [主说明中的首次登录方式](../../README.md)，请及时修改初始密码。每套库单独创建账号。

## 组员首次配置

1. 参照[主说明](../../README.md)安装 JDK 21、Node 24、pnpm 9.3、Python 3.9 以上及 Windows 的 py 启动器。准备 MySQL 8.0、带 redis-cli 的 Redis、Erlang、RabbitMQ、Neo4j Community 5.26、Nginx、Ollama 的 Windows 发行版。只需要程序文件，启动工具使用独立端口和数据目录。不要选择已有数据库的数据目录。
2. 从仓库根目录执行以下命令。示例中 D 盘目录可修改，Python 虚拟环境按本机路径创建。

```powershell
py -3 -m venv D:\ContiNew\venv
D:\ContiNew\venv\Scripts\python.exe -m pip install -r .\continew-admin\training-rag\requirements.txt -r .\deploy\windows\requirements.txt
ollama pull nomic-embed-text
ollama pull qwen2.5:3b
.\Team.cmd doctor
```

3. 首次运行缺少配置时，工具在仓库的上一级目录的 `local-runtime\team.json` 创建[配置样本](team.example.json)并退出。编辑这个外部文件，逐项填写绝对路径。models 指向含 blobs 和 manifests 的 Ollama 模型目录。runtime 必须是独立的空目录，建议使用英文无空格路径。不同副本用环境变量 `TRAINING_TEAM_CONFIG` 指向各自的外部 JSON，禁止共用数据目录。
4. face 为空时不启动人脸服务。需要时先按[人脸接入说明](../../组员人脸识别接入说明.md)准备环境，再将 face 设为包含 `venv` 和 `models/buffalo_l` 的目录。工具只复制三个模型，单独保存人脸模板。
5. 再运行 doctor、start。初次启动自动生成随机本地密钥、建库、配置复制和执行 Liquibase 迁移。先建主实例，再启动索引服务和另一实例。工具不会自动安装系统软件或下载模型。旧的 Start-Team.ps1 保留给单实例开发，Compose 流程仍可独立使用。

## 服务和数据

| 组件 | 端口 | 核对方式 |
|---|---|---|
| Nginx | 29881 前端，29880 API | 统一访问 29881，前端使用同源 /api |
| Spring Boot | 29380、29381 | 两个实例均启用建图和查询，不设置图谱专用路由 |
| 独立索引服务 | 29382、29383 | 带密钥读取 WSDL 并检查 RMI 端口 |
| MySQL | 26306、26307 | 复制 I/O 和 SQL 线程运行，从库超级只读 |
| Redis、RabbitMQ | 29379、27172 | 独立配置与队列，另预留 27182、25869 |
| Neo4j | 28474、28687 | 初始化时创建实体唯一性约束 |
| Ollama、人脸 | 11434、29100 | 启动检查模型列表，人脸服务可选 |

启动器复用已运行的 11434 服务，停止时不关闭外部启动的 Ollama。启动器保存 PID 与创建时间，只停止本套登记的进程。Windows 下部分进程树由系统终止，请先结束上传和问答。关闭 Redis 后需重新登录。停止后备份整个 runtime 及本机配置，勿共享 `keys.json`、日志、模型或个人数据。

若出现端口占用，先检查占用程序，避免混用其他副本。若基础服务不完整，先 stop 再 start。日志在 runtime 下的 logs 目录，网关访问记录在 training-access.log，耗时记录在 training-timing.log。状态检查主要验证端口和接口，具体业务按下方验收。

## GraphRAG 并发验收

旧版本升级前停止共享同一数据库的旧后端，备份数据，再一起升级 Java 与 training-graph/worker.py。不要让新旧图谱队列并行运行。此前已被清空且仍显示就绪的图谱，需要在资料行点一次“重建”。

1. 运行 status 确认 api、secondary 均为 OK。在工作台选择 GraphRAG，上传[设备位置与用途](../../任务3演示资料/A01_设备位置与用途.txt)。等待就绪后连续查看图谱。对照 training-access.log，确认 /api/training/graph/ 请求可落到两个端口并正常返回节点。
2. 选择 GraphRAG，上传[设备负责人](../../任务3演示资料/A02_设备负责人.txt)。右侧检索模式选 GraphRAG，询问“EQ-101数字示波器在哪里，由谁负责管理？”。必须引用两份资料，位置为青岚楼 201 室 A 柜，负责人为林老师。另一账号不能访问这两份资料。
3. 可在本套主库执行下方只读 SQL。正常首次建图应只处理一次。抽取中 graph_state 保持 pending，graph_due_at 每约 10 秒延期，成功后为 ready 且到期时间清空。仅在测试环境做故障演练。中断领取者后，约 45 秒内租约到期，另一实例在后续轮询中接管，完成时间还取决于模型速度。运行 start 补启离线实例。
4. 在位置资料行替换为改变地点的新版，确认只引用新版本。删除资料后再问，确认不再引用被删除版本。旧清理队列中误指向当前版本的任务会被丢弃。

```sql
SELECT id, version, graph_state, graph_attempts, graph_due_at
FROM continew_admin.training_document
ORDER BY updated_at DESC LIMIT 10;
```

任务最多自动尝试三次，超过上限可在工作台重试。模型抽取时不长期锁表。发布时先核对任务令牌、版本和租约，再在持有资料行锁期间授权子进程写入图谱。提交失败时数据库回滚，后续重试按同一版本替换 Neo4j 数据。两套数据库不共享分布式事务。
