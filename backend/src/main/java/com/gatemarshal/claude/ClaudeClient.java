package com.gatemarshal.claude;

import java.time.Duration;
import java.util.List;
import java.util.Map;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import com.anthropic.client.AnthropicClient;
import com.anthropic.client.okhttp.AnthropicOkHttpClient;
import com.anthropic.core.JsonValue;
import com.anthropic.core.http.StreamResponse;
import com.anthropic.errors.AnthropicException;
import com.anthropic.errors.AnthropicServiceException;
import com.anthropic.helpers.BetaMessageAccumulator;
import com.anthropic.models.beta.AnthropicBeta;
import com.anthropic.models.beta.messages.BetaCacheControlEphemeral;
import com.anthropic.models.beta.messages.BetaContentBlock;
import com.anthropic.models.beta.messages.BetaContentBlockParam;
import com.anthropic.models.beta.messages.BetaJsonOutputFormat;
import com.anthropic.models.beta.messages.BetaMessage;
import com.anthropic.models.beta.messages.BetaOutputConfig;
import com.anthropic.models.beta.messages.BetaRawMessageStreamEvent;
import com.anthropic.models.beta.messages.BetaTextBlockParam;
import com.anthropic.models.beta.messages.MessageCreateParams;

import lombok.extern.slf4j.Slf4j;
import tools.jackson.databind.json.JsonMapper;

/**
 * Calls Claude's Messages API (T16): cached system prompt, one user turn, the answer constrained to
 * a JSON schema (structured outputs), adaptive thinking at the configured effort, and server-side
 * refusal fallbacks. Streams the reply so long checks do not hit request timeouts.
 */
@Slf4j
@Component
public class ClaudeClient {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final String apiKey;
    private final String baseUrl;
    private final String model;
    private final BetaOutputConfig.Effort effort;
    private final long maxTokens;
    private final Duration timeout;
    private volatile AnthropicClient client;

    public ClaudeClient(@Value("${gatemarshal.claude.api-key:}") String apiKey,
            @Value("${gatemarshal.claude.base-url:https://api.anthropic.com}") String baseUrl,
            @Value("${gatemarshal.claude.model:claude-opus-5-6}") String model,
            @Value("${gatemarshal.claude.effort:high}") String effort,
            @Value("${gatemarshal.claude.max-tokens:16000}") long maxTokens,
            @Value("${gatemarshal.claude.timeout-seconds:300}") long timeoutSeconds) {
        this.apiKey = apiKey == null ? "" : apiKey.strip();
        this.baseUrl = baseUrl;
        this.model = model;
        this.effort = BetaOutputConfig.Effort.of(effort);
        this.maxTokens = maxTokens;
        this.timeout = Duration.ofSeconds(timeoutSeconds);
    }

    public boolean isConfigured() {
        return !apiKey.isEmpty();
    }

    public String getModel() {
        return model;
    }

    /** One call. Throws {@link ClaudeException} when the API fails; a cut-off or refused reply is returned as is. */
    public ClaudeReplyDto send(ClaudeRequestDto request) {
        if (!isConfigured()) {
            throw new IllegalStateException("Claude is not configured: set ANTHROPIC_API_KEY");
        }
        MessageCreateParams.Builder builder = MessageCreateParams.builder();
        if (request.getCachedUserPrefix() == null) {
            builder.addUserMessage(request.getUser());
        } else {
            builder.addUserMessageOfContentBlockParams(List.of(
                    BetaContentBlockParam.ofText(BetaTextBlockParam.builder()
                            .text(request.getCachedUserPrefix())
                            .cacheControl(BetaCacheControlEphemeral.builder().build())
                            .build()),
                    BetaContentBlockParam.ofText(request.getUser())));
        }
        MessageCreateParams params = builder
                .model(model)
                .maxTokens(maxTokens)
                .systemOfBetaTextBlockParams(List.of(BetaTextBlockParam.builder()
                        .text(request.getSystem())
                        .cacheControl(BetaCacheControlEphemeral.builder().build())
                        .build()))
                .outputConfig(BetaOutputConfig.builder()
                        .effort(request.getEffort() == null ? effort : BetaOutputConfig.Effort.of(request.getEffort()))
                        .format(BetaJsonOutputFormat.builder().schema(schema(request)).build())
                        .build())
                .addBeta(AnthropicBeta.SERVER_SIDE_FALLBACK_2026_07_01)
                .fallbacksDefault()
                .build();

        long start = System.nanoTime();
        BetaMessageAccumulator accumulator = BetaMessageAccumulator.create();
        try (StreamResponse<BetaRawMessageStreamEvent> stream = client().beta().messages().createStreaming(params)) {
            stream.stream().forEach(accumulator::accumulate);
        } catch (AnthropicServiceException e) {
            throw new ClaudeException("Claude API returned HTTP " + e.statusCode() + " for " + request.getLabel()
                    + ": " + e.getMessage(), e);
        } catch (AnthropicException e) {
            if (isTimeout(e)) {
                throw new ClaudeTimeoutException("Claude did not answer " + request.getLabel() + " within "
                        + timeout.toSeconds() + " s", timeout.toSeconds());
            }
            throw new ClaudeException("Could not reach Claude for " + request.getLabel() + ": " + e.getMessage(), e);
        }
        BetaMessage message = accumulator.message();
        long elapsed = (System.nanoTime() - start) / 1_000_000;

        String text = null;
        for (BetaContentBlock block : message.content()) {
            if (block.text().isPresent()) {
                text = block.text().get().text();
            }
        }
        ClaudeReplyDto reply = ClaudeReplyDto.builder()
                .messageId(message.id())
                .model(message.model().asString())
                .stopReason(message.stopReason().map(r -> r.asString()).orElse("unknown"))
                .text(text)
                .inputTokens(message.usage().inputTokens())
                .cacheReadTokens(message.usage().cacheReadInputTokens().orElse(0L))
                .cacheWriteTokens(message.usage().cacheCreationInputTokens().orElse(0L))
                .outputTokens(message.usage().outputTokens())
                .elapsedMillis(elapsed)
                .build();
        log.info("Claude {}: {}", request.getLabel(), reply.getUsageLine());
        return reply;
    }

    @SuppressWarnings("unchecked")
    private static BetaJsonOutputFormat.Schema schema(ClaudeRequestDto request) {
        Map<String, Object> schema = JSON.treeToValue(request.getSchema(), Map.class);
        BetaJsonOutputFormat.Schema.Builder builder = BetaJsonOutputFormat.Schema.builder();
        schema.forEach((key, value) -> builder.putAdditionalProperty(key, JsonValue.from(value)));
        return builder.build();
    }

    private AnthropicClient client() {
        AnthropicClient c = client;
        if (c == null) {
            synchronized (this) {
                if (client == null) {
                    client = AnthropicOkHttpClient.builder()
                            .apiKey(apiKey)
                            .baseUrl(baseUrl)
                            .timeout(timeout)
                            .maxRetries(2)
                            .build();
                }
                c = client;
            }
        }
        return c;
    }

    /** True when the request ran out of time, rather than failing (T42). */
    static boolean isTimeout(Throwable e) {
        for (Throwable t = e; t != null; t = t.getCause()) {
            if (t instanceof java.io.InterruptedIOException || t instanceof java.net.http.HttpTimeoutException
                    || t instanceof java.util.concurrent.TimeoutException) {
                return true;
            }
        }
        return false;
    }
}
