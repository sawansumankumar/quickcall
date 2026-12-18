package com.quickcall.model;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

public class Room {
    private final String code;
    private final RoomType type;
    private final Instant createdAt;
    private final Map<String, Peer> peers = new ConcurrentHashMap<>();

    public Room(String code, RoomType type, Instant createdAt) {
        this.code = code;
        this.type = type;
        this.createdAt = createdAt;
    }

    public String getCode() { return code; }
    public RoomType getType() { return type; }
    public Instant getCreatedAt() { return createdAt; }
    public synchronized List<Peer> addPeer(Peer peer) {
        if (peers.size() >= 2) {
            throw new IllegalStateException("Room is full");
        }
        List<Peer> existing = new ArrayList<>(peers.values());
        peers.put(peer.id(), peer);
        return existing;
    }
    public synchronized Peer removePeer(String peerId) {
        return peers.remove(peerId);
    }
    public synchronized List<Peer> peers() { return new ArrayList<>(peers.values()); }
    public synchronized int peerCount() { return peers.size(); }
    public synchronized boolean containsPeer(String peerId) { return peers.containsKey(peerId); }
}
