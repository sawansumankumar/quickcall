package com.quickcall;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.client.standard.StandardWebSocketClient;
import org.springframework.web.socket.handler.TextWebSocketHandler;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class SignalingWebSocketIntegrationTest {
    @LocalServerPort int port;
    @Autowired ObjectMapper mapper;

    @Test
    void twoClientsExchangeOfferAndAnswer() throws Exception {
        String base = "http://localhost:" + port;
        HttpRequest create = HttpRequest.newBuilder(URI.create(base + "/api/rooms"))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString("{\"type\":\"VIDEO\"}"))
                .build();
        String body = HttpClient.newHttpClient().send(create, HttpResponse.BodyHandlers.ofString()).body();
        String code = mapper.readTree(body).path("code").asText();

        TestClient first = connect();
        TestClient second = connect();
        first.send(Map.of("type", "join", "code", code));
        JsonNode firstJoined = first.await("joined");
        second.send(Map.of("type", "join", "code", code));
        JsonNode secondJoined = second.await("joined");
        assertThat(firstJoined.path("isInitiator").asBoolean()).isTrue();
        assertThat(secondJoined.path("isInitiator").asBoolean()).isFalse();
        first.await("peer-joined");

        first.send(Map.of("type", "offer", "sdp", "fake-offer"));
        assertThat(second.await("offer").path("sdp").asText()).isEqualTo("fake-offer");
        second.send(Map.of("type", "answer", "sdp", "fake-answer"));
        assertThat(first.await("answer").path("sdp").asText()).isEqualTo("fake-answer");
        first.close();
        second.close();
    }

    private TestClient connect() throws Exception {
        TestClient client = new TestClient(mapper);
        new StandardWebSocketClient().execute(client, URI.create("ws://localhost:" + port + "/ws/signaling").toString()).get(5, TimeUnit.SECONDS);
        client.awaitOpen();
        return client;
    }

    static class TestClient extends TextWebSocketHandler {
        private final ObjectMapper mapper;
        private final BlockingQueue<JsonNode> messages = new LinkedBlockingQueue<>();
        private final BlockingQueue<WebSocketSession> sessions = new LinkedBlockingQueue<>();
        TestClient(ObjectMapper mapper) { this.mapper = mapper; }
        @Override public void afterConnectionEstablished(WebSocketSession session) { sessions.offer(session); }
        @Override protected void handleTextMessage(WebSocketSession session, TextMessage message) throws Exception { messages.offer(mapper.readTree(message.getPayload())); }
        void awaitOpen() throws InterruptedException {
            long deadline = System.nanoTime() + Duration.ofSeconds(5).toNanos();
            while (sessions.peek() == null && System.nanoTime() < deadline) Thread.sleep(25);
            assertThat(sessions.peek()).isNotNull();
        }
        void send(Object value) throws Exception { sessions.peek().sendMessage(new TextMessage(mapper.writeValueAsString(value))); }
        JsonNode await(String type) throws InterruptedException {
            long deadline = System.nanoTime() + Duration.ofSeconds(5).toNanos();
            while (System.nanoTime() < deadline) {
                JsonNode node = messages.poll(250, TimeUnit.MILLISECONDS);
                if (node != null && type.equals(node.path("type").asText())) return node;
            }
            throw new AssertionError("Timed out waiting for " + type);
        }
        void close() throws Exception { if (sessions.peek() != null) sessions.peek().close(); }
    }
}
