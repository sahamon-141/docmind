package com.example.docmind.ai;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.prompt.ChatOptions;
import org.springframework.ai.chat.prompt.Prompt;
import reactor.core.publisher.Flux;

import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Sends every chat request to the primary model (OpenAI) and, if that call fails, repeats it on the
 * fallback model (Gemini).
 * <ul>
 *   <li>The fallback receives the messages only. Provider-specific options such as the OpenAI model name
 *       are dropped, so it uses its own configured model.</li>
 *   <li>A stream falls back only if the primary failed before sending any text; once tokens have reached
 *       the user, switching models would splice two different answers together, so the error is surfaced.</li>
 * </ul>
 */
public class FallbackChatModel implements ChatModel {
    private static final Logger log = LoggerFactory.getLogger(FallbackChatModel.class);

    private final ChatModel primary;
    private final ChatModel fallback;
    private final String primaryName;
    private final String fallbackName;

    public FallbackChatModel(ChatModel primary, String primaryName, ChatModel fallback, String fallbackName) {
        this.primary = primary;
        this.fallback = fallback;
        this.primaryName = primaryName;
        this.fallbackName = fallbackName;
    }

    @Override
    public ChatResponse call(Prompt prompt) {
        try {
            return primary.call(prompt);
        } catch (RuntimeException e) {
            logFallback(e);
            return fallback.call(forFallback(prompt));
        }
    }

    @Override
    public Flux<ChatResponse> stream(Prompt prompt) {
        AtomicBoolean emitted = new AtomicBoolean(false);
        return Flux.defer(() -> primary.stream(prompt))
                .doOnNext(response -> emitted.set(true))
                .onErrorResume(e -> {
                    if (emitted.get()) {
                        return Flux.error(e);
                    }
                    logFallback(e);
                    return fallback.stream(forFallback(prompt));
                });
    }

    @Override
    public ChatOptions getDefaultOptions() {
        return primary.getDefaultOptions();
    }

    private static Prompt forFallback(Prompt prompt) {
        return new Prompt(prompt.getInstructions());
    }

    private void logFallback(Throwable e) {
        // the exception message can contain request details, so only its type is logged
        log.warn("{} chat call failed ({}); answering with {}", primaryName, e.getClass().getSimpleName(), fallbackName);
    }
}
