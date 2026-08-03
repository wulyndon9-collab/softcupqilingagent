# SafeOps 单机 Docker 部署

该部署将前端、后端和 PostgreSQL 放入同一台 Linux 主机。浏览器只访问 `web` 容器；数据库没有宿主机端口映射，后端只在 Docker 内网可达。

## 架构前提

此 Compose 文件面向 `x86_64` 或 `aarch64` Linux 主机。请先执行 `uname -m`。若结果是 `loongarch64`（龙芯），不要使用该 Compose 文件：当前 Docker 官方 PostgreSQL 镜像不发布 LoongArch 变体，导入 x86 镜像会导致 `exec format error`。龙芯麒麟主机应使用原生 Java 服务，并连接原生安装或外置管理的 PostgreSQL。

## 麒麟龙芯原生 PostgreSQL 启动

适用于 `loongarch64` 麒麟 V11。安装并初始化 PostgreSQL 后，复制 `config/safeops-postgres.env.example` 为 `config/safeops-postgres.env`，填入数据库密码及必要的真实 LLM 配置，并执行 `chmod 600 config/safeops-postgres.env`。

使用 `scripts/start-linux-postgres.sh` 启动。脚本会从该受限环境文件读取连接参数，验证数据库连通性，启动 SafeOps 和控制台，并报告 Flyway 已应用迁移数量；不要求在终端手动导出密码或 API Key。启动前会检查后端和控制台端口，若被旧进程占用会直接失败并给出排查命令，避免误连到旧版本服务。

停止原生 PostgreSQL 运行模式时执行 `scripts/stop-linux-postgres.sh`。该脚本只会停止带有当前项目 PID 记录且命令行归属当前项目目录的后端和控制台进程，不会按端口盲目终止其他服务。

升级前端后请从根路径 `http://127.0.0.1:15175/` 重新打开；控制台会对 HTML 入口返回禁止缓存响应，防止旧 `index.html` 请求已不存在的哈希资源。若浏览器仍保留旧页，执行一次 `Ctrl+Shift+R` 强制刷新。

环境文件不属于交付物：不得提交版本库、截图或复制到公开位置。当前会话记录仅保存在浏览器本地存储；新建会话才会清空当前对话视图。

单机试运行环境的 `SAFEOPS_LOCAL_DEFAULT_ROLE` 默认值为 `ADMIN`，便于在未接入 JWT 身份提供方时进行规划器切换和审批链路验证。启用 `jwt-auth` 后，此默认值不会生效，角色只能来自已验证令牌中的声明；不要将无 JWT 的默认管理员模式视为严格生产身份认证。

这是一套适合答辩、内网演示和单机试运行的部署，不替代 `docker-compose.production.example.yml` 所代表的严格生产部署（外部身份认证、远程执行器、分布式限流和外部审计锚点）。

## 启动

1. 在部署目录复制配置：`cp .env.single-host.example .env.single-host`。
2. 编辑 `.env.single-host`，设置高强度 `POSTGRES_PASSWORD`；若使用真实模型，再设置四个 `SAFEOPS_LLM_*` 值。密钥只保存在该文件，权限应为 `chmod 600 .env.single-host`。
3. 在 Windows 开发机执行 `mvn -B -DskipTests package` 与 `cd web && npm run build`，确保 `target/` 和 `web/dist/` 是最新产物。单机 Compose 只把这两个已构建产物装入运行时镜像，不会在服务器下载 Maven/npm 依赖。
4. 执行：`docker compose --env-file .env.single-host -f docker-compose.single-host.yml up -d --build`。
5. 验证：`docker compose --env-file .env.single-host -f docker-compose.single-host.yml ps`。默认只允许服务器本机浏览器打开 `http://127.0.0.1:8080`；只有在防火墙/TLS 反向代理已配置时才将 `SAFEOPS_WEB_BIND` 改为 `0.0.0.0`。

## 运维命令

- 查看服务日志：`docker compose --env-file .env.single-host -f docker-compose.single-host.yml logs -f backend`
- 停止但保留数据：`docker compose --env-file .env.single-host -f docker-compose.single-host.yml down`
- 重新启动：重复启动命令；PostgreSQL 数据由 `safeops_postgres_data` 卷持久化。
- 不要执行 `down -v`，它会删除数据库卷。
