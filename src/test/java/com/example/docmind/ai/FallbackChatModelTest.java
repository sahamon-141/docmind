package com.example.docmind.ai;

import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.ChatOptions;
import org.springframework.ai.chat.prompt.Prompt;
import reactor.core.publisher.Flux;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class FallbackChatModelTest {

    /** Minimal ChatModel double: answers with a fixed text, or fails, and records the prompts it got. */
    static class FakeModel implements ChatModel {
        final String answer;
        boolean failCall;
        Flux<String> streamTokens;
        final List<Prompt> prompts = new ArrayList<>();

        FakeModel(String answer) {
            this.answer = answer;
            this.streamTokens = Flux.just(answer);
        }

        @Override
        public ChatResponse call(Prompt prompt) {
            prompts.add(prompt);
            if (failCall) throw new IllegalStateException("429 insufficient_quota");
            return response(answer);
        }

        @Override
        public Flux<ChatResponse> stream(Prompt prompt) {
            prompts.add(prompt);
            return streamTokens.map(FallbackChatModelTest::response);
        }
    }

    private static ChatResponse response(String text) {
        return new ChatResponse(List.of(new Generation(new AssistantMessage(text))));
    }

    private static String text(ChatResponse r) {
        return r.getResult().getOutput().getText();
    }

    private final FakeModel openAi = new FakeModel("from openai");
    private final FakeModel gemini = new FakeModel("from gemini");
    private final FallbackChatModel model = new FallbackChatModel(openAi, "OpenAI", gemini, "Gemini");
    private final Prompt prompt = new Prompt(List.of(new UserMessage("question")),
            ChatOptions.builder().model("gpt-4o-mini").build());

    @Test
    void usesThePrimaryWhenItSucceeds() {
        assertThat(text(model.call(prompt))).isEqualTo("from openai");
        assertThat(gemini.prompts).isEmpty();
    }

    @Test
    void fallsBackWhenThePrimaryFailsAndDropsPrimarySpecificOptions() {
        openAi.failCall = true;
        assertThat(text(model.call(prompt))).isEqualTo("from gemini");
        Prompt sent = gemini.prompts.get(0);
        assertThat(sent.getInstructions()).isEqualTo(prompt.getInstructions());
        // the OpenAI model name must not be sent to Gemini
        assertThat(sent.getOptions() == null || sent.getOptions().getModel() == null).isTrue();
    }

    @Test
    void propagatesTheErrorWhenBothFail() {
        openAi.failCall = true;
        gemini.failCall = true;
        assertThatThrownBy(() -> model.call(prompt)).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void streamFallsBackWhenThePrimaryFailsBeforeAnyToken() {
        openAi.streamTokens = Flux.error(new IllegalStateException("401"));
        gemini.streamTokens = Flux.just("from ", "gemini");
        List<String> tokens = model.stream(prompt).map(FallbackChatModelTest::text).collectList().block();
        assertThat(tokens).containsExactly("from ", "gemini");
    }

    @Test
    void streamDoesNotSwitchModelsAfterTokensWereSent() {
        openAi.streamTokens = Flux.concat(Flux.just("partial "), Flux.error(new IllegalStateException("connection reset")));
        List<String> received = new ArrayList<>();
        assertThatThrownBy(() -> model.stream(prompt).map(FallbackChatModelTest::text).doOnNext(received::add).blockLast())
                .hasMessageContaining("connection reset");
        assertThat(received).containsExactly("partial ");
        assertThat(gemini.prompts).isEmpty();
    }

    @Test
    void streamFallsBackWhenThePrimaryThrowsImmediately() {
        FakeModel throwing = new FakeModel("unused") {
            @Override
            public Flux<ChatResponse> stream(Prompt p) {
                throw new IllegalStateException("bad key");
            }
        };
        FallbackChatModel m = new FallbackChatModel(throwing, "OpenAI", gemini, "Gemini");
        assertThat(m.stream(prompt).map(FallbackChatModelTest::text).collectList().block()).containsExactly("from gemini");
    }
}
