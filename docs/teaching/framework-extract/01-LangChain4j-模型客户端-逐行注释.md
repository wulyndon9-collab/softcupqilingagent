# 01：LangChain4j 模型客户端（逐行）

生产源码：[LangChain4jLlmPlannerClient.java](../../../src/main/java/com/cup/opsagent/planner/llm/provider/LangChain4jLlmPlannerClient.java)。下面省略 Java `package` 和 import 的机械声明，保留全部业务代码与每个 LangChain4j API 调用。

```java
// Spring 创建一个单例 Bean；其他类通过接口 LlmPlannerClient 依赖它。
@Component
public class LangChain4jLlmPlannerClient implements LlmPlannerClient {

    // 配置：provider、baseUrl、apiKey、model、温度、超时等；不直接信任，调用前校验。
    private final LlmProviderProperties properties;
    // 负责把用户输入和 RAG 上下文组织为 system/user 消息；提示词和传输层分离。
    private final LlmPromptFactory promptFactory;

    // Spring 构造器注入两个依赖；字段随后保持不可变。
    public LangChain4jLlmPlannerClient(LlmProviderProperties properties, LlmPromptFactory promptFactory) {
        this.properties = properties;       // 保存供应商配置。
        this.promptFactory = promptFactory; // 保存消息工厂。
    }

    // 无 RAG 场景的接口实现。
    @Override
    public String createPlanJson(String userInput) {
        return createPlanJson(userInput, null); // 统一转给完整重载，避免两套调用逻辑。
    }

    // 有无 RAG 都从这个方法发起模型请求。
    @Override
    public String createPlanJson(String userInput, String ragContext) {
        properties.validateForLlmMode(); // 先失败闭合：URL、密钥、模型和 profile 不合法时绝不联网。
        try {
            OpenAiChatModel chatModel = model(); // LangChain4j API：构建可执行的聊天模型适配器。
            List<ChatMessage> messages = messages(userInput, ragContext); // 生成 LangChain4j 消息列表。
            Map<String, Object> customParameters = profile().customParameters(properties); // 厂商专属字段。
            if (customParameters.isEmpty()) { // 没有专属字段时使用最简单的 LangChain4j 调用。
                return chatModel.chat(messages).aiMessage().text(); // chat() 返回响应；aiMessage().text() 取最终文本。
            }
            return chatModel.chat( // LangChain4j API：发送完整 ChatRequest，而非仅消息列表。
                    ChatRequest.builder() // Builder 创建请求对象。
                        .messages(messages) // 写入 system/user 消息。
                        .parameters( // 写入 OpenAI 传输层参数。
                            OpenAiChatRequestParameters.builder() // OpenAI 兼容参数 Builder。
                                .customParameters(customParameters) // 写入 GLM / Qwen / DeepSeek 等特有字段。
                                .build() // 固化参数对象。
                        )
                        .build() // 固化 ChatRequest。
                ).aiMessage().text(); // 取模型最终文本；仍不是可执行命令。
        } catch (LlmProviderException exception) { // 项目已分类的配置/供应商异常。
            throw exception; // 原样抛出，以便重试和审计能识别错误类别。
        } catch (RuntimeException exception) { // LangChain4j、HTTP、序列化等其他运行时异常。
            throw new LlmProviderException( // 转换为项目统一异常。
                LlmProviderErrorCode.LLM_PROVIDER_SERVER_ERROR, // 统一错误码。
                "LangChain4j chat request failed", // 不泄漏密钥和响应内容的安全消息。
                exception // 保留根因，仅供受控日志使用。
            );
        }
    }

    // 把项目配置转成 LangChain4j 的 OpenAiChatModel。
    private OpenAiChatModel model() {
        LlmProviderProfiles.Profile profile = profile(); // 先解析明确的供应商能力档案。
        var builder = OpenAiChatModel.builder() // LangChain4j API：创建模型 Builder。
            .baseUrl(trimTrailingSlash(properties.getBaseUrl())) // 设置 API 根地址，例如 GLM v4 根地址。
            .apiKey(properties.getApiKey()) // 设置 Bearer 密钥；绝不记录到日志。
            .modelName(properties.getModel()) // 设置模型名，例如 glm-4.7。
            .maxTokens(properties.getMaxOutputTokens()) // 设置该 OpenAI 适配器的 max_tokens 输出上限。
            .timeout(Duration.ofMillis( // LangChain4j 使用一个总请求超时；取连接/读取超时中的较大值。
                Math.max(properties.getConnectTimeoutMs(), properties.getReadTimeoutMs())
            ))
            .responseFormat( // 请求结构化输出格式。
                properties.isResponseFormatJsonObject() ? ResponseFormat.JSON : ResponseFormat.TEXT
            );
        if (profile.sendTemperature(properties)) { // 仅在该模型 profile 明确允许时发送温度。
            builder.temperature(properties.getTemperature()); // LangChain4j API：设置 temperature。
        }
        return builder.build(); // LangChain4j API：创建不可变、可调用的模型对象。
    }

    // 统一从 provider 字符串取得能力档案；未知供应商会失败闭合。
    private LlmProviderProfiles.Profile profile() {
        return LlmProviderProfiles.resolve(properties.getProvider());
    }

    // 先由项目提示词工厂生成 DTO，再转为 LangChain4j 消息对象。
    private List<ChatMessage> messages(String userInput, String ragContext) {
        List<OpenAiChatMessage> source = ragContext == null // 根据是否有 RAG 上下文选择提示词模板。
            ? promptFactory.createMessages(userInput) // 无检索上下文的消息。
            : promptFactory.createMessages(userInput, ragContext); // 含检索上下文的消息。
        return source.stream().map(this::toLangChainMessage).toList(); // DTO 列表映射为框架消息列表。
    }

    // 将项目的角色文本转换为 LangChain4j 强类型消息。
    private ChatMessage toLangChainMessage(OpenAiChatMessage message) {
        if ("system".equalsIgnoreCase(message.role())) { // system 消息拥有更高提示词优先级。
            return SystemMessage.from(message.content()); // LangChain4j API：构造 SystemMessage。
        }
        return UserMessage.from(message.content()); // LangChain4j API：构造 UserMessage。
    }
}
```

## 这段代码真正负责什么

`OpenAiChatModel` 只负责传输、消息格式和响应抽取；`LlmProviderProfiles` 决定可选参数；`LlmPlanValidator` 才决定模型文本能否成为候选计划。不要把 `.chat(...).text()` 误解为“模型已经执行了工具”。
