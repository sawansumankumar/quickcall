package com.quickcall.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

@ConfigurationProperties(prefix = "quickcall")
public class QuickCallProperties {
    private Rooms rooms = new Rooms();
    private Ice ice = new Ice();
    private RateLimit rateLimit = new RateLimit();

    public Rooms getRooms() { return rooms; }
    public void setRooms(Rooms rooms) { this.rooms = rooms; }
    public Ice getIce() { return ice; }
    public void setIce(Ice ice) { this.ice = ice; }
    public RateLimit getRateLimit() { return rateLimit; }
    public void setRateLimit(RateLimit rateLimit) { this.rateLimit = rateLimit; }

    public static class Rooms {
        private Duration idleExpiry = Duration.ofMinutes(10);
        public Duration getIdleExpiry() { return idleExpiry; }
        public void setIdleExpiry(Duration idleExpiry) { this.idleExpiry = idleExpiry; }
    }

    public static class Ice {
        private List<String> stunUrls = new ArrayList<>(List.of("stun:stun.l.google.com:19302"));
        private List<String> turnUrls = new ArrayList<>(List.of("turn:localhost:3478?transport=udp", "turn:localhost:3478?transport=tcp"));
        private String turnSecret = "quickcall-dev-secret";
        private Duration credentialTtl = Duration.ofHours(1);
        private String meteredCredentialsUrl = "";

        public List<String> getStunUrls() { return stunUrls; }
        public void setStunUrls(List<String> stunUrls) { this.stunUrls = stunUrls; }
        public List<String> getTurnUrls() { return turnUrls; }
        public void setTurnUrls(List<String> turnUrls) { this.turnUrls = turnUrls; }
        public String getTurnSecret() { return turnSecret; }
        public void setTurnSecret(String turnSecret) { this.turnSecret = turnSecret; }
        public Duration getCredentialTtl() { return credentialTtl; }
        public void setCredentialTtl(Duration credentialTtl) { this.credentialTtl = credentialTtl; }
        public String getMeteredCredentialsUrl() { return meteredCredentialsUrl; }
        public void setMeteredCredentialsUrl(String meteredCredentialsUrl) { this.meteredCredentialsUrl = meteredCredentialsUrl; }
    }

    public static class RateLimit {
        private int maxCreates = 10;
        private Duration window = Duration.ofMinutes(1);
        public int getMaxCreates() { return maxCreates; }
        public void setMaxCreates(int maxCreates) { this.maxCreates = maxCreates; }
        public Duration getWindow() { return window; }
        public void setWindow(Duration window) { this.window = window; }
    }
}
