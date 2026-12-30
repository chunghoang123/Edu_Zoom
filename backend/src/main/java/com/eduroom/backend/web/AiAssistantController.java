package com.eduroom.backend.web;

import com.eduroom.backend.security.CurrentUser;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@RestController
@RequestMapping("/api/ai")
@Tag(name = "Trợ lý AI", description = "Proxy gọi NVIDIA NIM (Qwen 4) hỗ trợ tạo câu hỏi, lớp học và buổi học")
public class AiAssistantController {

    private final ObjectMapper objectMapper;
    private final HttpClient httpClient;
    private final String baseUrl;
    private final String serverApiKey;
    private final String defaultModel;

    public AiAssistantController(
            ObjectMapper objectMapper,
            @Value("${eduroom.ai.base-url:https://integrate.api.nvidia.com/v1}") String baseUrl,
            @Value("${eduroom.ai.api-key:}") String serverApiKey,
            @Value("${eduroom.ai.model:qwen/qwen4-35b-a3b}") String defaultModel) {
        this.objectMapper = objectMapper;
        this.baseUrl = baseUrl != null ? baseUrl.replaceAll("/+$", "") : "https://integrate.api.nvidia.com/v1";
        this.serverApiKey = serverApiKey != null ? serverApiKey.trim() : "";
        this.defaultModel = (defaultModel != null && !defaultModel.isBlank())
                ? defaultModel.trim()
                : "qwen/qwen4-35b-a3b";
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(15))
                .build();
    }

    public record AiStatusResponse(boolean configured, String provider, String model) {}

    public record AiChatRequest(
            String systemPrompt,
            String prompt,
            String model,
            String apiKey,
            Double temperature,
            Integer maxTokens) {}

    public record AiChatResponse(String content, String model, String provider) {}

    @GetMapping("/status")
    @Operation(summary = "Kiểm tra trạng thái cấu hình AI trên máy chủ")
    public AiStatusResponse status() {
        CurrentUser.require();
        return new AiStatusResponse(!serverApiKey.isBlank(), "nvidia", defaultModel);
    }

    @PostMapping("/chat")
    @Operation(summary = "Gọi NVIDIA NIM (Qwen 4) để phân tích yêu cầu và sinh JSON cấu trúc")
    public AiChatResponse chat(@RequestBody AiChatRequest request) {
        CurrentUser.require();

        if (request == null || request.prompt() == null || request.prompt().isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Nội dung yêu cầu AI không được để trống.");
        }

        String effectiveKey = (request.apiKey() != null && !request.apiKey().isBlank())
                ? request.apiKey().trim()
                : serverApiKey;
        if (effectiveKey.isBlank()) {
            throw new ResponseStatusException(
                    HttpStatus.SERVICE_UNAVAILABLE,
                    "Chưa cấu hình NVIDIA API Key trên máy chủ (EDUROOM_AI_API_KEY) hoặc trong cài đặt chatbox.");
        }

        String effectiveModel = (request.model() != null && !request.model().isBlank())
                ? request.model().trim()
                : defaultModel;
        double temperature = request.temperature() != null ? request.temperature() : 0.35;
        int maxTokens = request.maxTokens() != null
                ? Math.max(256, Math.min(4096, request.maxTokens()))
                : 3072;

        try {
            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("model", effectiveModel);
            payload.put(
                    "messages",
                    List.of(
                            Map.of(
                                    "role",
                                    "system",
                                    "content",
                                    request.systemPrompt() != null ? request.systemPrompt() : ""),
                            Map.of("role", "user", "content", request.prompt().trim())));
            payload.put("temperature", temperature);
            payload.put("max_tokens", maxTokens);

            String bodyJson = objectMapper.writeValueAsString(payload);
            HttpRequest httpRequest = HttpRequest.newBuilder()
                    .uri(URI.create(baseUrl + "/chat/completions"))
                    .timeout(Duration.ofSeconds(60))
                    .header("Authorization", "Bearer " + effectiveKey)
                    .header("Content-Type", "application/json")
                    .header("Accept", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(bodyJson))
                    .build();

            HttpResponse<String> httpResponse =
                    httpClient.send(httpRequest, HttpResponse.BodyHandlers.ofString());

            if (httpResponse.statusCode() < 200 || httpResponse.statusCode() >= 300) {
                String snippet = httpResponse.body() != null
                        ? httpResponse.body().substring(0, Math.min(240, httpResponse.body().length()))
                        : "";
                throw new ResponseStatusException(
                        HttpStatus.BAD_GATEWAY,
                        "NVIDIA NIM trả về lỗi (" + httpResponse.statusCode() + "): " + snippet);
            }

            JsonNode root = objectMapper.readTree(httpResponse.body());
            JsonNode messageNode = root.path("choices").path(0).path("message");
            String content = messageNode.path("content").asText("");
            if (content.isBlank()) {
                content = messageNode.path("reasoning_content").asText("");
            }
            if (content.isBlank()) {
                throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "NVIDIA NIM không trả về nội dung.");
            }
            return new AiChatResponse(content, effectiveModel, "nvidia");
        } catch (ResponseStatusException e) {
            throw e;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ResponseStatusException(HttpStatus.GATEWAY_TIMEOUT, "Yêu cầu tới NVIDIA NIM bị ngắt.");
        } catch (Exception e) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_GATEWAY,
                    "Không thể kết nối NVIDIA NIM: " + e.getMessage());
        }
    }
}
