package org.example.statsplugin;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import jakarta.annotation.PreDestroy;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.TextWebSocketHandler;

import java.io.IOException;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Holds the open sockets and pushes either a "snapshot" (full state, on connect)
 * or a "delta" (only fields that changed since the last broadcast) to all clients.
 *
 * Wire protocol — every message is a JSON object:
 *   { "type": "snapshot" | "delta", "data": { ... } }
 *
 * For player additions/removals the "players.list" map gains a new UUID key
 * (full object) or sets an existing key to JSON null (signals removal).
 */
@Component
public class StatsBroadcaster extends TextWebSocketHandler {

    private static final Logger LOG = Logger.getLogger(StatsBroadcaster.class.getName());

    private final ObjectMapper mapper;
    private final Set<WebSocketSession> sessions = ConcurrentHashMap.newKeySet();
    private final ExecutorService sender;
    private final Object lock = new Object();

    private volatile ObjectNode lastSnapshot;

    public int activeSessionCount() {
        int n = 0;
        for (WebSocketSession s : sessions) if (s.isOpen()) n++;
        return n;
    }

    public StatsBroadcaster(ObjectMapper mapper) {
        this.mapper = mapper;
        this.sender = Executors.newSingleThreadExecutor(r -> {
            Thread t = new Thread(r, "stats-broadcaster");
            t.setDaemon(true);
            return t;
        });
    }

    @Override
    public void afterConnectionEstablished(WebSocketSession session) {
        sessions.add(session);
        ObjectNode snap;
        synchronized (lock) {
            snap = lastSnapshot;
        }
        if (snap != null) {
            sender.execute(() -> sendTo(session, "snapshot", snap));
        }
    }

    @Override
    public void afterConnectionClosed(WebSocketSession session, CloseStatus status) {
        sessions.remove(session);
    }

    /**
     * Called from the main server thread by {@link StatsCollector}. Computes the
     * delta against the previous snapshot and hands the send off to a dedicated
     * thread so we never block the tick loop on network I/O.
     */
    public void publish(ObjectNode current) {
        ObjectNode toSend;
        String type;
        synchronized (lock) {
            ObjectNode prev = lastSnapshot;
            lastSnapshot = current;
            if (prev == null) {
                toSend = current;
                type = "snapshot";
            } else {
                ObjectNode diff = JsonDiff.diff(prev, current, mapper);
                if (diff == null || diff.isEmpty()) return;
                toSend = diff;
                type = "delta";
            }
        }
        sender.execute(() -> broadcast(type, toSend));
    }

    private void broadcast(String type, ObjectNode payload) {
        String json = wrap(type, payload);
        if (json == null) return;
        TextMessage msg = new TextMessage(json);
        for (WebSocketSession s : sessions) {
            if (!s.isOpen()) continue;
            try {
                s.sendMessage(msg);
            } catch (IOException | IllegalStateException e) {
                LOG.log(Level.FINE, "dropping session " + s.getId(), e);
                try { s.close(CloseStatus.SERVER_ERROR); } catch (IOException ignored) {}
                sessions.remove(s);
            }
        }
    }

    private void sendTo(WebSocketSession s, String type, ObjectNode payload) {
        if (!s.isOpen()) return;
        String json = wrap(type, payload);
        if (json == null) return;
        try {
            s.sendMessage(new TextMessage(json));
        } catch (IOException | IllegalStateException e) {
            LOG.log(Level.FINE, "initial send failed for session " + s.getId(), e);
        }
    }

    private String wrap(String type, ObjectNode payload) {
        ObjectNode env = mapper.createObjectNode();
        env.put("type", type);
        env.set("data", payload);
        try {
            return mapper.writeValueAsString(env);
        } catch (JsonProcessingException e) {
            LOG.log(Level.WARNING, "failed to serialise stats payload", e);
            return null;
        }
    }

    @PreDestroy
    public void shutdown() {
        for (WebSocketSession s : sessions) {
            try { s.close(CloseStatus.GOING_AWAY); } catch (IOException ignored) {}
        }
        sessions.clear();
        sender.shutdown();
        try {
            if (!sender.awaitTermination(2, TimeUnit.SECONDS)) sender.shutdownNow();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            sender.shutdownNow();
        }
    }
}
