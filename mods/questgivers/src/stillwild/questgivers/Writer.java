package stillwild.questgivers;

import com.anthropic.client.AnthropicClient;
import com.anthropic.client.okhttp.AnthropicOkHttpClient;
import com.anthropic.core.JsonValue;
import com.anthropic.errors.AnthropicServiceException;
import com.anthropic.models.beta.messages.BetaFallbacksParam;
import com.anthropic.models.beta.messages.BetaJsonOutputFormat;
import com.anthropic.models.beta.messages.BetaMessage;
import com.anthropic.models.beta.messages.BetaOutputConfig;
import com.anthropic.models.beta.messages.BetaStopReason;
import com.anthropic.models.beta.messages.MessageCreateParams;
import com.google.gson.Gson;
import com.google.gson.JsonObject;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.stream.Collectors;

/**
 * Asks Claude for short pieces of in-world text. Calls run on their own thread, never on the server
 * thread. Every method returns empty when no model is configured, the hourly limit is reached or the
 * call fails, and the caller then keeps its written template.
 */
public final class Writer {

    private static final String FALLBACK_BETA = "server-side-fallback-2026-07-01";
    private static final Gson GSON = new Gson();

    private final Config.Llm cfg;
    private final AnthropicClient client;
    private final ExecutorService executor;
    private final ArrayDeque<Long> recent = new ArrayDeque<>();
    private int consecutiveFailures;

    public Writer(Config.Llm cfg) {
        this.cfg = cfg;
        this.client = createClient(cfg);
        this.executor = Executors.newSingleThreadExecutor(r -> {
            Thread t = new Thread(r, "questgivers-writer");
            t.setDaemon(true);
            return t;
        });
    }

    private static AnthropicClient createClient(Config.Llm cfg) {
        if ("off".equalsIgnoreCase(cfg.mode)) {
            QuestGivers.LOG.info("Language model is switched off in the config; using written templates.");
            return null;
        }
        try {
            String key = System.getenv(cfg.apiKeyEnv);
            AnthropicOkHttpClient.Builder builder = AnthropicOkHttpClient.builder();
            if (key != null && !key.isBlank()) {
                builder.apiKey(key);
            } else if (System.getenv("ANTHROPIC_AUTH_TOKEN") != null || System.getenv("ANTHROPIC_PROFILE") != null) {
                builder.fromEnv();
            } else {
                QuestGivers.LOG.info("No Claude credential found (environment variable {} is not set); using written templates.",
                        cfg.apiKeyEnv);
                return null;
            }
            AnthropicClient c = builder.timeout(Duration.ofSeconds(cfg.timeoutSeconds)).maxRetries(1).build();
            QuestGivers.LOG.info("Dialogue will be written by {}.", cfg.model);
            return c;
        } catch (RuntimeException e) {
            QuestGivers.LOG.warn("Could not set up the Claude client, using written templates: {}", e.toString());
            return null;
        }
    }

    public boolean enabled() {
        return client != null && consecutiveFailures < 5;
    }

    public void shutdown() {
        executor.shutdownNow();
    }

    /**
     * @param fields name -> description of each piece of text wanted
     * @return the pieces by name, or empty if nothing could be written
     */
    public CompletableFuture<Optional<Map<String, String>>> write(String task, LinkedHashMap<String, String> fields) {
        if (!enabled() || !underLimit()) {
            return CompletableFuture.completedFuture(Optional.empty());
        }
        return CompletableFuture.supplyAsync(() -> call(task, fields), executor);
    }

    private synchronized boolean underLimit() {
        long now = System.currentTimeMillis();
        while (!recent.isEmpty() && now - recent.peekFirst() > 3_600_000L) {
            recent.removeFirst();
        }
        if (recent.size() >= cfg.maxRequestsPerHour) {
            return false;
        }
        recent.addLast(now);
        return true;
    }

    private Optional<Map<String, String>> call(String task, LinkedHashMap<String, String> fields) {
        try {
            Map<String, Object> properties = new LinkedHashMap<>();
            fields.forEach((name, description) -> properties.put(name, Map.of("type", "string", "description", description)));
            BetaJsonOutputFormat.Schema schema = BetaJsonOutputFormat.Schema.builder()
                    .putAdditionalProperty("type", JsonValue.from("object"))
                    .putAdditionalProperty("properties", JsonValue.from(properties))
                    .putAdditionalProperty("required", JsonValue.from(List.copyOf(fields.keySet())))
                    .putAdditionalProperty("additionalProperties", JsonValue.from(false))
                    .build();
            MessageCreateParams.Builder params = MessageCreateParams.builder()
                    .model(cfg.model)
                    .maxTokens(4000L)
                    .system(systemPrompt())
                    .outputConfig(BetaOutputConfig.builder()
                            .effort(BetaOutputConfig.Effort.of(cfg.effort.toLowerCase()))
                            .format(BetaJsonOutputFormat.builder().schema(schema).build())
                            .build())
                    .addUserMessage(task);
            if (supportsServerFallback(cfg.model)) {
                // If a safety classifier declines the request, let the API retry on a fallback model.
                params.addBeta(FALLBACK_BETA).fallbacks(BetaFallbacksParam.ofDefault());
            }
            BetaMessage message = client.beta().messages().create(params.build());
            if (message.stopReason().map(r -> r.equals(BetaStopReason.REFUSAL)).orElse(false)) {
                QuestGivers.LOG.warn("The model declined a dialogue request; using the written template.");
                return Optional.empty();
            }
            String text = message.content().stream()
                    .flatMap(block -> block.text().stream())
                    .map(t -> t.text())
                    .collect(Collectors.joining());
            JsonObject json = GSON.fromJson(text, JsonObject.class);
            Map<String, String> out = new LinkedHashMap<>();
            for (String name : fields.keySet()) {
                if (json == null || !json.has(name) || json.get(name).getAsString().isBlank()) {
                    return Optional.empty();
                }
                out.put(name, json.get(name).getAsString().strip());
            }
            consecutiveFailures = 0;
            return Optional.of(out);
        } catch (AnthropicServiceException e) {
            consecutiveFailures++;
            QuestGivers.LOG.warn("Claude API error (status {}): {}{}", e.statusCode(), e.getMessage(),
                    consecutiveFailures >= 5 ? ". Too many failures in a row; using written templates until restart." : "");
            return Optional.empty();
        } catch (RuntimeException e) {
            consecutiveFailures++;
            QuestGivers.LOG.warn("Dialogue request failed: {}", e.toString());
            return Optional.empty();
        }
    }

    private static boolean supportsServerFallback(String model) {
        return model.startsWith("claude-opus-5") || model.startsWith("claude-fable-5") || model.startsWith("claude-sonnet-5-5");
    }

    private String systemPrompt() {
        return "You write short lines of dialogue for characters in a quiet survival game set in a wide, cold, sparsely "
                + "settled wilderness. The player meets these characters in small villages.\n\n"
                + "Tone: " + cfg.tone + "\n"
                + "Language: write everything in " + cfg.language + ".\n\n"
                + "The game has already decided the facts you are given: who the character is, what they ask for and what "
                + "they pay. Keep every fact exactly as given, including numbers and names, and do not invent further "
                + "tasks, rewards, places or people the player would then look for. The player reads your text in a small "
                + "dialog window, so each piece is plain prose without markup, lists or quotation marks around it. The "
                + "character speaks in the first person and never mentions quests, levels, experience points or the game.";
    }
}
