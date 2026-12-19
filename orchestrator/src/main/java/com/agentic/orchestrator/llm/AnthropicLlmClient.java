package com.agentic.orchestrator.llm;

import com.agentic.orchestrator.util.Json;
import com.anthropic.client.AnthropicClient;
import com.anthropic.client.okhttp.AnthropicOkHttpClient;
import com.anthropic.errors.AnthropicServiceException;
import com.anthropic.errors.RateLimitException;
import com.anthropic.models.messages.Message;
import com.anthropic.models.messages.MessageCreateParams;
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

    private final AnthropicClient client;
    private final String model;
    private final String fallbackModel;

    public AnthropicLlmClient(String model, String fallbackModel) {
        this.client = AnthropicOkHttpClient.fromEnv();
        this.model = model;
        this.fallbackModel = fallbackModel;
    }

    public static AnthropicLlmClient fromEnv() {
        String model = System.getenv().getOrDefault("ORCH_MODEL", DEFAULT_MODEL);
        String fallback = System.getenv().getOrDefault("ORCH_FALLBACK_MODEL", DEFAULT_FALLBACK_MODEL);
        return new AnthropicLlmClient(model, fallback);
    }

    @Override
    public LlmResponse complete(LlmRequest request) {
        long start = System.nanoTime();
        try {
            String used = model;
            Message message = send(model, request);
            if (message.stopReason().map(r -> r.equals(StopReason.REFUSAL)).orElse(false)) {
                used = fallbackModel;
                message = send(fallbackModel, request);
            }
            if (message.stopReason().map(r -> r.equals(StopReason.MAX_TOKENS)).orElse(false)) {
                throw new LlmException("response truncated at max_tokens", true);
            }
            String text = message.content().stream()
                    .flatMap(b -> b.text().stream())
                    .map(t -> t.text())
                    .collect(Collectors.joining("\n"));
            long millis = (System.nanoTime() - start) / 1_000_000;
            return new LlmResponse(text, used, "live", "recorded-live",
                    Json.sha256(request.system() + "\n\n" + request.prompt()), true,
                    message.usage().inputTokens(), message.usage().outputTokens(), millis);
        } catch (RateLimitException e) {
            throw new LlmException("rate limited: " + e.getMessage(), true, e);
        } catch (AnthropicServiceException e) {
            throw new LlmException("API error " + e.statusCode() + ": " + e.getMessage(), e.statusCode() >= 500, e);
        } catch (RuntimeException e) {
            if (e instanceof LlmException le) {
                throw le;
            }
            throw new LlmException("LLM call failed: " + e.getMessage(), true, e);
        }
    }

    private Message send(String modelId, LlmRequest request) {
        MessageCreateParams params = MessageCreateParams.builder()
                .model(modelId)
                .maxTokens(request.maxTokens())
                .system(request.system())
                .addUserMessage(request.prompt())
                .build();
        return client.messages().create(params);
    }

    @Override
    public String mode() {
        return "live";
    }
}
