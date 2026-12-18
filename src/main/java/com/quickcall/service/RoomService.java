package com.quickcall.service;

import com.quickcall.config.QuickCallProperties;
import com.quickcall.model.Peer;
import com.quickcall.model.Room;
import com.quickcall.model.RoomType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

@Service
public class RoomService {
    private static final Logger log = LoggerFactory.getLogger(RoomService.class);
    private final ConcurrentMap<String, Room> rooms = new ConcurrentHashMap<>();
    private final CodeGenerator codeGenerator;
    private final QuickCallProperties properties;
    private final Clock clock;

    public RoomService(CodeGenerator codeGenerator, QuickCallProperties properties, Clock clock) {
        this.codeGenerator = codeGenerator;
        this.properties = properties;
        this.clock = clock;
    }

    public Room createRoom(RoomType type) {
        for (int attempt = 0; attempt < 100; attempt++) {
            String code = codeGenerator.nextCode();
            Room room = new Room(code, type, Instant.now(clock));
            if (rooms.putIfAbsent(code, room) == null) {
                log.info("room_created code={} type={}", code, type);
                return room;
            }
        }
        throw new IllegalStateException("Unable to allocate a unique room code");
    }

    public Optional<Room> find(String code) {
        return Optional.ofNullable(rooms.get(normalize(code)));
    }

    public JoinResult join(String code, Peer peer) {
        Room room = rooms.get(normalize(code));
        if (room == null) throw new RoomNotFoundException(code);
        try {
            List<Peer> existing = room.addPeer(peer);
            log.info("peer_joined code={} peerId={} peerCount={}", room.getCode(), peer.id(), existing.size() + 1);
            return new JoinResult(room, existing, existing.isEmpty());
        } catch (IllegalStateException ex) {
            throw new RoomFullException(code);
        }
    }

    public LeaveResult leave(String code, String peerId) {
        Room room = rooms.get(normalize(code));
        if (room == null) return new LeaveResult(List.of(), false);
        room.removePeer(peerId);
        List<Peer> remaining = room.peers();
        boolean removed = remaining.isEmpty() && rooms.remove(room.getCode(), room);
        if (removed) log.info("room_removed_empty code={}", room.getCode());
        log.info("peer_left code={} peerId={} remaining={}", room.getCode(), peerId, remaining.size());
        return new LeaveResult(remaining, removed);
    }

    @Scheduled(fixedDelayString = "${quickcall.rooms.cleanup-interval:30000}")
    public void cleanupExpired() {
        Instant cutoff = Instant.now(clock).minus(properties.getRooms().getIdleExpiry());
        rooms.forEach((code, room) -> {
            if (room.peerCount() == 0 && room.getCreatedAt().isBefore(cutoff) && rooms.remove(code, room)) {
                log.info("room_expired code={} age={}", code, Duration.between(room.getCreatedAt(), Instant.now(clock)));
            }
        });
    }

    public int roomCount() { return rooms.size(); }

    private String normalize(String code) { return code == null ? "" : code.trim().toUpperCase(); }

    public record JoinResult(Room room, List<Peer> existingPeers, boolean initiator) {}
    public record LeaveResult(List<Peer> remainingPeers, boolean roomRemoved) {}

    public static class RoomNotFoundException extends RuntimeException {
        public RoomNotFoundException(String code) { super("Room not found: " + code); }
    }
    public static class RoomFullException extends RuntimeException {
        public RoomFullException(String code) { super("Room is full: " + code); }
    }
}
