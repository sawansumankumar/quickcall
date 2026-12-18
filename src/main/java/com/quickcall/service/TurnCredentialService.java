package com.quickcall.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.quickcall.config.QuickCallProperties;
import org.springframework.stereotype.Service;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.UUID;

@Service
public class    TurnCredentialService {
    private final QuickCallProperties properties;
    private final Clock clock;
    private final ObjectMapper mapper;
    private final HttpClient httpClient;

    public TurnCredentialService(QuickCallProperties properties, Clock clock, ObjectMapper mapper) {
        this.properties = properties;
        this.clock = clock;
        this.mapper = mapper;
        this.httpClient = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    }

    public IceConfig getIceConfig() {
        QuickCallProperties.Ice ice = properties.getIce();
        if (ice.getMeteredCredentialsUrl() != null && !ice.getMeteredCredentialsUrl().isBlank()) {
            return getMeteredIceConfig(ice.getMeteredCredentialsUrl());
        }
        List<IceServer> servers = new java.util.ArrayList<>();
        if (ice.getStunUrls() != null && !ice.getStunUrls().isEmpty()) {
            servers.add(new IceServer(ice.getStunUrls(), null, null));
        }
        if (ice.getTurnUrls() != null && !ice.getTurnUrls().isEmpty()) {
            long expiry = Instant.now(clock).plus(ice.getCredentialTtl()).getEpochSecond();
            String username = expiry + ":" + UUID.randomUUID();
            servers.add(new IceServer(ice.getTurnUrls(), username, sign(username, ice.getTurnSecret())));
        }
        return new IceConfig(servers);
    }

    private IceConfig getMeteredIceConfig(String credentialsUrl) {
        try {
            HttpRequest request = HttpRequest.newBuilder(URI.create(credentialsUrl))
                    .timeout(Duration.ofSeconds(10))
                    .header("Accept", "application/json")
                    .GET()
                    .build();
            HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() / 100 != 2) {
                throw new IllegalStateException("TURN provider returned HTTP " + response.statusCode());
            }
            JsonNode payload = mapper.readTree(response.body());
            if (!payload.isArray()) throw new IllegalStateException("TURN provider returned an invalid ICE server list");
            List<IceServer> servers = new ArrayList<>();
            for (JsonNode item : payload) {
                List<String> urls = new ArrayList<>();
                JsonNode urlNode = item.get("urls");
                if (urlNode != null && urlNode.isArray()) urlNode.forEach(node -> urls.add(node.asText()));
                else if (urlNode != null && urlNode.isTextual()) urls.add(urlNode.asText());
                if (!urls.isEmpty()) {
                    servers.add(new IceServer(urls, textOrNull(item.get("username")), textOrNull(item.get("credential"))));
                }
            }
            if (servers.isEmpty()) throw new IllegalStateException("TURN provider returned no usable ICE servers");
            return new IceConfig(servers);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("TURN provider request was interrupted", ex);
        } catch (Exception ex) {
            throw new IllegalStateException("Unable to load managed TURN credentials", ex);
        }
    }

    private String textOrNull(JsonNode node) {
        return node == null || node.isNull() ? null : node.asText();
    }

    private String sign(String username, String secret) {
        try {
            Mac mac = Mac.getInstance("HmacSHA1");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA1"));
            return Base64.getEncoder().encodeToString(mac.doFinal(username.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception ex) {
            throw new IllegalStateException("Unable to create TURN credentials", ex);
        }
    }

    public record IceConfig(List<IceServer> iceServers) {}
    public record IceServer(List<String> urls, String username, String credential) {}
}
