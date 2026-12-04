package com.example.docmind.config;

import com.example.docmind.ai.FallbackChatModel;
import com.google.genai.Client;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.google.genai.GoogleGenAiChatModel;
import org.springframework.ai.google.genai.GoogleGenAiChatOptions;
import org.springframework.ai.openai.OpenAiChatModel;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;

/**
 * OpenAI first, Gemini when OpenAI fails. Active only when OpenAI is the chat provider
 * (AI_PROVIDER=openai, the default), the fallback is enabled and a Gemini API key is configured.
 * The ChatClient used by RagService then talks to this composite model.
 */
@Configuration
// a property condition, not @ConditionalOnBean: user configuration is evaluated before the auto-configured models exist
@ConditionalOnExpression("${app.ai.chat-fallback.enabled:true}"
        + " and '${spring.ai.model.chat:openai}' == 'openai'"
        + " and !'${app.ai.chat-fallback.gemini-api-key:}'.isBlank()")
public class AiFallbackConfig {
    private static final Logger log = LoggerFactory.getLogger(AiFallbackConfig.class);

    @Bean
    @Primary
    public ChatModel openAiWithGeminiFallback(OpenAiChatModel openAiChatModel, AppProperties appProperties) {
        AppProperties.ChatFallbackProperties props = appProperties.getAi().getChatFallback();
        GoogleGenAiChatModel gemini = GoogleGenAiChatModel.builder()
                .genAiClient(Client.builder().apiKey(props.getGeminiApiKey()).build())
                .options(GoogleGenAiChatOptions.builder()
                        .model(props.getGeminiModel())
                        .temperature(props.getTemperature())
                        .build())
                .build();
        log.info("Chat fallback enabled: OpenAI first, then Gemini ({})", props.getGeminiModel());
        return new FallbackChatModel(openAiChatModel, "OpenAI", gemini, "Gemini");
    }
}
