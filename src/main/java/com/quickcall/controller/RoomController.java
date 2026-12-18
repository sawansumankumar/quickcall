package com.quickcall.controller;

import com.quickcall.model.Room;
import com.quickcall.model.RoomType;
import com.quickcall.service.RoomService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.util.Map;

@RestController
@RequestMapping("/api/rooms")
public class RoomController {
    private final RoomService roomService;
    private final CreationRateLimiter rateLimiter;

    public RoomController(RoomService roomService, CreationRateLimiter rateLimiter) {
        this.roomService = roomService;
        this.rateLimiter = rateLimiter;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public CreateRoomResponse create(@Valid @RequestBody CreateRoomRequest request, HttpServletRequest httpRequest) {
        String address = httpRequest.getRemoteAddr();
        if (!rateLimiter.allow(address)) {
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "Too many rooms created from this address");
        }
        Room room = roomService.createRoom(request.type());
        return new CreateRoomResponse(room.getCode(), room.getType());
    }

    @GetMapping("/{code}")
    public RoomStatus get(@PathVariable String code) {
        Room room = roomService.find(code).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Room not found"));
        return new RoomStatus(true, room.getType(), room.peerCount() >= 2);
    }

    public record CreateRoomRequest(@NotNull RoomType type) {}
    public record CreateRoomResponse(String code, RoomType type) {}
    public record RoomStatus(boolean exists, RoomType type, boolean full) {}
}
