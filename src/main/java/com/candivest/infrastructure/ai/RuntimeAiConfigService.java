package com.candivest.infrastructure.ai;

import com.candivest.domain.config.AiProperties;
import org.springframework.stereotype.Component;

import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Properties;

// Gerencia em tempo real a chave GEMINI_API_KEY e o modelo ativo (env var ou arquivo local ignorado pelo Git), sem nunca expor o segredo em endpoints GET.
@Component
public class RuntimeAiConfigService {

    private final AiProperties defaults;
    private volatile String activeApiKey;
    private volatile String activeModel;

    public RuntimeAiConfigService(AiProperties defaults) {
        this.defaults = defaults;
        this.activeApiKey = defaults.apiKey() == null ? "" : defaults.apiKey().trim();
        this.activeModel = defaults.model() == null || defaults.model().isBlank()
                ? "gemini-helium"
                : defaults.model().trim();
        loadFromLocalFileIfNeeded();
    }

    public boolean hasApiKey() {
        return activeApiKey != null && !activeApiKey.isBlank();
    }

    public String apiKey() {
        return activeApiKey == null ? "" : activeApiKey;
    }

    public String activeModel() {
        return activeModel;
    }

    public synchronized Map<String, Object> updateRuntimeConfig(String newApiKey, String requestedModel, boolean clearKey) {
        if (requestedModel != null && !requestedModel.isBlank()) {
            String cleanModel = requestedModel.trim();
            if (allowedModels().contains(cleanModel)) {
                this.activeModel = cleanModel;
            }
        }

        if (clearKey) {
            this.activeApiKey = "";
        } else if (newApiKey != null && !newApiKey.isBlank()) {
            this.activeApiKey = newApiKey.trim();
        }

        persistToLocalFile();
        return getPublicStatus();
    }

    public Map<String, Object> getPublicStatus() {
        boolean connected = hasApiKey();
        return Map.of(
                "geminiConnected", connected,
                "activeModel", activeModel,
                "engineLabel", connected ? activeModel : "Motor Conversacional Local",
                "availableModels", allowedModels()
        );
    }

    private List<String> allowedModels() {
        String primary = defaults.model() == null || defaults.model().isBlank() ? "gemini-helium" : defaults.model();
        String lite = defaults.fallbackLiteModel() == null || defaults.fallbackLiteModel().isBlank()
                ? "gemini-3.5-flash-lite"
                : defaults.fallbackLiteModel();
        return primary.equals(lite) ? List.of(primary) : List.of("gemini-helium", lite);
    }

    private void loadFromLocalFileIfNeeded() {
        Path file = resolveLocalFile();
        if (file == null || !Files.exists(file)) {
            return;
        }
        try (InputStream in = Files.newInputStream(file)) {
            Properties props = new Properties();
            props.load(in);
            if (!hasApiKey()) {
                String savedKey = props.getProperty("gemini.api.key", "").trim();
                if (!savedKey.isBlank()) {
                    this.activeApiKey = savedKey;
                }
            }
            String savedModel = props.getProperty("gemini.model", "").trim();
            if (!savedModel.isBlank() && allowedModels().contains(savedModel)) {
                this.activeModel = savedModel;
            }
        } catch (Exception ignored) {
        }
    }

    private void persistToLocalFile() {
        Path file = resolveLocalFile();
        if (file == null) {
            return;
        }
        try {
            if (!hasApiKey()) {
                Files.deleteIfExists(file);
                return;
            }
            Properties props = new Properties();
            props.setProperty("gemini.api.key", this.activeApiKey);
            props.setProperty("gemini.model", this.activeModel);
            try (OutputStream out = Files.newOutputStream(file)) {
                props.store(out, "Configuracao local do Candivest IA (ignorado no Git)");
            }
        } catch (Exception ignored) {
        }
    }

    private Path resolveLocalFile() {
        String path = defaults.localConfigFile();
        if (path == null || path.isBlank()) {
            return null;
        }
        return Path.of(path);
    }
}
