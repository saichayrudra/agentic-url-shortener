package com.agentic.orchestrator.llm;

import com.agentic.orchestrator.util.Json;
import com.anthropic.client.AnthropicClient;
import com.anthropic.client.okhttp.AnthropicOkHttpClient;
import com.anthropic.core.http.StreamResponse;
import com.anthropic.errors.AnthropicServiceException;
import com.anthropic.errors.RateLimitException;
import com.anthropic.helpers.MessageAccumulator;
import com.anthropic.models.messages.Message;
import com.anthropic.models.messages.MessageCreateParams;
import com.anthropic.models.messages.RawMessageStreamEvent;
import com.anthropic.models.messages.StopReason;
import java.util.stream.Collectors;

/**
 * Live mode through the official Anthropic Java SDK. Reads credentials from the environment
 * (ANTHROPIC_API_KEY). If the primary model declines a request (stop reason "refusal"), the
 * request is sent once to a fallback model; the SDK itself retries transient HTTP errors.
 */
public class AnthropicLlmClient implements LlmClient {

    public static final String DEFAULT_MODEL = "claude-opus-5-5";
    public static final String DEFAULT_FALLBACK_MODEL = "claude-opus-4-8";
    /** Output ceiling of the default models; the last resort when an answer is truncated. */
    static final int MAX_OUTPUT_TOKENS = 128_000;
    /**
     * Minimum output budget per call. The agents' own limits size the visible answer, but adaptive
     * thinking spends from the same budget, so a tight limit truncates long answers (it did for the
     * testing agent in the first live run). Override with ORCH_MAX_TOKENS.
     */
    static final int DEFAULT_OUTPUT_BUDGET = 64_000;

    private final AnthropicClient client;
    private final String model;
    private final String fallbackModel;
    private final int outputBudget;

    public AnthropicLlmClient(String model, String fallbackModel, int outputBudget) {
        this.client = AnthropicOkHttpClient.fromEnv();
        this.model = model;
        this.fallbackModel = fallbackModel;
        this.outputBudget = Math.min(outputBudget, MAX_OUTPUT_TOKENS);
    }

    /** Fails fast, before any node runs, when no credentials are configured. */
    public static AnthropicLlmClient fromEnv() {
        String key = System.getenv("ANTHROPIC_API_KEY");
        String token = System.getenv("ANTHROPIC_AUTH_TOKEN");
        if ((key == null || key.isBlank()) && (token == null || token.isBlank())) {
            throw new IllegalArgumentException("live and record modes need ANTHROPIC_API_KEY in the environment"
                    + " (export it in your shell; never put it in a file in this repository)");
        }
        String model = System.getenv().getOrDefault("ORCH_MODEL", DEFAULT_MODEL);
        String fallback = System.getenv().getOrDefault("ORCH_FALLBACK_MODEL", DEFAULT_FALLBACK_MODEL);
        int budget;
        try {
            budget = Integer.parseInt(System.getenv().getOrDefault("ORCH_MAX_TOKENS", String.valueOf(DEFAULT_OUTPUT_BUDGET)));
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("ORCH_MAX_TOKENS must be a whole number of tokens");
        }
        return new AnthropicLlmClient(model, fallback, budget);
    }

    @Override
    public LlmResponse complete(LlmRequest request) {
        long start = System.nanoTime();
        try {
            String used = model;
            int budget = Math.max(request.maxTokens(), outputBudget);
            Message message = send(model, request, budget);
            if (stoppedFor(message, StopReason.REFUSAL)) {
                used = fallbackModel;
                message = send(fallbackModel, request, budget);
            }
            if (stoppedFor(message, StopReason.MAX_TOKENS) && budget < MAX_OUTPUT_TOKENS) {
                // Sending the same request with the same limit cannot succeed (adaptive thinking also
                // spends from this budget), so retry once at the model's output ceiling.
                budget = MAX_OUTPUT_TOKENS;
                message = send(used, request, budget);
            }
            if (stoppedFor(message, StopReason.MAX_TOKENS)) {
                throw new LlmException("response truncated at max_tokens (" + budget
                        + "); the answer is too long: split the work or return less", LlmException.Kind.TRANSIENT);
            }
            String text = message.content().stream()
                    .flatMap(b -> b.text().stream())
                    .map(t -> t.text())
                    .collect(Collectors.joining("\n"));
            long millis = (System.nanoTime() - start) / 1_000_000;
            return new LlmResponse(text, used, "live", "recorded-live",
                    Json.promptHash(request.system(), request.prompt()), "live",
                    message.usage().inputTokens(), message.usage().outputTokens(), millis);
        } catch (RateLimitException e) {
            throw new LlmException("rate limited: " + e.getMessage(), LlmException.Kind.TRANSIENT, e);
        } catch (AnthropicServiceException e) {
            // 4xx (bad key, no access, unknown model, malformed request) will fail the same way again.
            throw new LlmException("API error " + e.statusCode() + ": " + e.getMessage(), classify(e.statusCode(),
                    String.valueOf(e.getMessage())), e);
        } catch (RuntimeException e) {
            if (e instanceof LlmException le) {
                throw le;
            }
            throw new LlmException("LLM call failed: " + e.getMessage(), LlmException.Kind.TRANSIENT, e);
        }
    }

    /**
     * Errors inside a stream arrive after the HTTP 200 header, so for them the error type in the body
     * decides (the first live run hit a billing error this way). Overload and server errors are worth
     * retrying; authentication, permission, billing and request errors are not.
     */
    static LlmException.Kind classify(int status, String message) {
        if (status == 200) {
            return message.contains("overloaded_error") || message.contains("api_error")
                    || message.contains("rate_limit_error") || message.contains("timeout_error")
                    ? LlmException.Kind.TRANSIENT : LlmException.Kind.CONFIG;
        }
        return status >= 500 || status == 408 || status == 409 || status == 429
                ? LlmException.Kind.TRANSIENT : LlmException.Kind.CONFIG;
    }

    private static boolean stoppedFor(Message message, StopReason reason) {
        return message.stopReason().map(r -> r.equals(reason)).orElse(false);
    }

    /** Streams the response (large budgets must stream) and returns the assembled message. */
    private Message send(String modelId, LlmRequest request, int maxTokens) {
        MessageCreateParams params = MessageCreateParams.builder()
                .model(modelId)
                .maxTokens(maxTokens)
                .system(request.system())
                .addUserMessage(request.prompt())
                .build();
        MessageAccumulator accumulator = MessageAccumulator.create();
        try (StreamResponse<RawMessageStreamEvent> stream = client.messages().createStreaming(params)) {
            stream.stream().forEach(accumulator::accumulate);
        }
        return accumulator.message();
    }

    @Override
    public String mode() {
        return "live";
    }
}
