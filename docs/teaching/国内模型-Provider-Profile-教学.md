# 国内模型接入：为什么不能只写“OpenAI 兼容”

## 这次修改解决了什么

`/v1/chat/completions` 只统一了请求的大致外形：`model`、`messages`、`choices`。它**不**保证可选参数含义相同。

以前的写法会对所有供应商统一发送 `temperature`、`max_tokens`、`response_format` 和 `thinking`。现在由 `LlmProviderProfiles` 决定每一家能发送哪些字段；未知的兼容地址默认只发送必需字段，并拒绝未经验证的 JSON / 思考模式配置。

| provider 配置值 | 已明确处理的差异 | 本项目的行为 |
| --- | --- | --- |
| `bigmodel` / `glm` / `zhipu` | GLM 使用 `do_sample`、`thinking.type`、`response_format` | 温度为 0 时发送 `do_sample=false`；可发送 `thinking:{type:disabled}` 与 JSON 对象输出 |
| `deepseek` | 思考模式时不应依赖 temperature；思考内容需要在多轮工具调用中保留 | 思考开启时不发送 temperature；本项目的规划器是单轮 JSON 规划，不把思考内容用于工具多轮 |
| `qwen` / `dashscope` | 通义的兼容接口使用顶层 `enable_thinking` | 把通用 `enabled/disabled` 转成 `enable_thinking:true/false` |
| `minimax` | 思考开关采用 `thinking.type`，常用 `adaptive/disabled` | 转成对应的 MiniMax 值；JSON 模式暂时默认拒绝，先验证你选的模型/端点 |
| `openai-compatible` | 仅知道“请求外形类似”，能力未知 | 拒绝 JSON 模式和思考模式的假设；只用必需字段 |

这就是框架封装仍然有价值的边界：LangChain4j 负责消息对象、HTTP、序列化、异常模型；`Provider Profile` 负责协议差异。两层都需要，不能由任意一层替代。

## 你当前的 GLM 配置

你的上一个版本配置的是：`https://open.bigmodel.cn/api/paas/v4` + `glm-4.7`，并要求 JSON 对象、关闭思考。已经将启动脚本改为 `SAFEOPS_LLM_PROVIDER=bigmodel`，而不是危险的 `openai-compatible`。

我使用该配置发出了一次最小真实预检请求（不输出密钥和内容）：服务返回 1 个 choice，且 `message.content` 是 JSON 对象。这验证了本项目 GLM profile 使用的 `do_sample=false`、`thinking:{type:"disabled"}`、`response_format:{type:"json_object"}` 组合可被当前端点接受。

启动真实验证：

```powershell
cd D:\AI进阶路线超级无敌版\qilingos-safeops-agent
./scripts/start-real-llm-validation.ps1
```

你的旧版 `OPS_AGENT_LLM_*` 配置也已保留为应用属性的兼容回退（`SAFEOPS_*` 优先）。新的配置请始终使用 `SAFEOPS_*` 前缀；`.env` 文件本身仍需由启动脚本或 dotenv 工具导入，Spring Boot 不会自动读取它。

## 代码如何流动

```mermaid
flowchart LR
    A[application.properties / SAFEOPS_*] --> B[LlmProviderProperties]
    B --> C[LlmProviderProfiles]
    C -->|验证能力、选可选参数| D[LangChain4j OpenAiChatModel]
    D --> E[供应商 chat/completions]
    E --> F[LlmPlanValidator]
    F --> G[审批、策略、审计、执行]
```

供应商不能绕过最后三步。即便模型返回了 JSON，也只是“候选计划”，不是可直接执行的命令。

## 官方协议依据与使用建议

- 智谱 GLM 文档说明了 `thinking`、`do_sample`、`max_tokens` 与 JSON object 输出：[GLM 对话补全 API](https://zhipu-ef7018ed.mintlify.app/api-reference/%E6%A8%A1%E5%9E%8B-api/%E5%AF%B9%E8%AF%9D%E8%A1%A5%E5%85%A8)。
- DeepSeek 文档说明思考模式下部分采样参数无效，以及多轮工具调用要保留 reasoning content：[DeepSeek Thinking Mode](https://api-docs.deepseek.com/guides/thinking_mode/)。
- 阿里云文档说明其 OpenAI 兼容调用中的 `enable_thinking` 差异：[Qwen OpenAI Chat Completions](https://help.aliyun.com/zh/model-studio/qwen-api-via-openai-chat-completions)。

接入新模型的正确顺序是：先查该模型的官方“模型级”参数说明，再新增一个 profile 和单元测试，最后使用一条无副作用的最小请求预检。不要因为 URL 能返回 `choices`，就推断所有 OpenAI 参数都可用。
