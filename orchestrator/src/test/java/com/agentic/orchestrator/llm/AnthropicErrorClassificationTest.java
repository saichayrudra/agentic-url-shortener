package com.agentic.orchestrator.llm;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class AnthropicErrorClassificationTest {

    @Test
    void onlyTransientErrorsAreRetried() {
        assertThat(AnthropicLlmClient.classify(401, "authentication_error")).isEqualTo(LlmException.Kind.CONFIG);
        assertThat(AnthropicLlmClient.classify(400, "invalid_request_error")).isEqualTo(LlmException.Kind.CONFIG);
        assertThat(AnthropicLlmClient.classify(529, "overloaded_error")).isEqualTo(LlmException.Kind.TRANSIENT);
        assertThat(AnthropicLlmClient.classify(429, "rate_limit_error")).isEqualTo(LlmException.Kind.TRANSIENT);
    }

    @Test
    void errorsInsideAStreamAreClassifiedByTheirType() {
        // As seen in the live run: HTTP 200, then a billing error in the stream.
        assertThat(AnthropicLlmClient.classify(200, "Your credit balance is too low ... type: invalid_request_error"))
                .isEqualTo(LlmException.Kind.CONFIG);
        assertThat(AnthropicLlmClient.classify(200, "Overloaded (type: overloaded_error)"))
                .isEqualTo(LlmException.Kind.TRANSIENT);
    }
}
