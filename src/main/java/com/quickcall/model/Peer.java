package com.quickcall.model;

import org.springframework.web.socket.WebSocketSession;

public record Peer(String id, WebSocketSession session) {
}
