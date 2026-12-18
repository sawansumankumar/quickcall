package com.quickcall.service;

import com.quickcall.config.QuickCallProperties;
import com.quickcall.model.Peer;
import com.quickcall.model.RoomType;
import org.junit.jupiter.api.Test;
import org.springframework.web.socket.WebSocketSession;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

class RoomServiceTest {
    @Test
    void rejectsThirdPeerAtomically() {
        RoomService service = new RoomService(new CodeGenerator(), new QuickCallProperties(), Clock.systemUTC());
        String code = service.createRoom(RoomType.VIDEO).getCode();
        service.join(code, peer("one"));
        service.join(code, peer("two"));
        assertThatThrownBy(() -> service.join(code, peer("three")))
                .isInstanceOf(RoomService.RoomFullException.class);
        assertThat(service.find(code).orElseThrow().peerCount()).isEqualTo(2);
    }

    @Test
    void removesUnjoinedRoomAfterIdleExpiry() {
        MutableClock clock = new MutableClock(Instant.parse("2026-01-01T00:00:00Z"));
        QuickCallProperties properties = new QuickCallProperties();
        properties.getRooms().setIdleExpiry(Duration.ofMinutes(10));
        RoomService service = new RoomService(new CodeGenerator(), properties, clock);
        String code = service.createRoom(RoomType.VOICE).getCode();
        clock.advance(Duration.ofMinutes(10).plusSeconds(1));
        service.cleanupExpired();
        assertThat(service.find(code)).isEmpty();
    }

    private Peer peer(String id) {
        return new Peer(id, mock(WebSocketSession.class));
    }

    private static final class MutableClock extends Clock {
        private Instant current;
        private MutableClock(Instant current) { this.current = current; }
        private void advance(Duration duration) { current = current.plus(duration); }
        @Override public ZoneId getZone() { return ZoneId.of("UTC"); }
        @Override public Clock withZone(ZoneId zone) { return this; }
        @Override public Instant instant() { return current; }
    }
}
