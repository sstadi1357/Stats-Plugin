package org.example.statsplugin;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.server.ServerHttpRequest;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.WebSocketHandler;
import org.springframework.web.socket.server.HandshakeInterceptor;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Map;

/**
 * Validates HTTP Basic credentials on the WebSocket upgrade. When
 * {@code stats.auth.enabled=false} this is a passthrough — every handshake is
 * accepted. Browsers cannot send custom WebSocket headers, so leave auth off
 * if you want to connect directly from a browser-based dashboard.
 */
@Component
public class BasicAuthHandshakeInterceptor implements HandshakeInterceptor {

    private final boolean enabled;
    private final String expectedUser;
    private final String expectedPass;

    public BasicAuthHandshakeInterceptor(@Value("${stats.auth.enabled:false}") boolean enabled,
                                         @Value("${stats.auth.username:}") String expectedUser,
                                         @Value("${stats.auth.password:}") String expectedPass) {
        this.enabled = enabled;
        this.expectedUser = expectedUser;
        this.expectedPass = expectedPass;
    }

    @Override
    public boolean beforeHandshake(ServerHttpRequest request, ServerHttpResponse response,
                                   WebSocketHandler wsHandler, Map<String, Object> attributes) {
        if (!enabled) return true;

        String header = request.getHeaders().getFirst("Authorization");
        if (header == null || !header.regionMatches(true, 0, "Basic ", 0, 6)) {
            return reject(response);
        }
        String decoded;
        try {
            decoded = new String(Base64.getDecoder().decode(header.substring(6).trim()), StandardCharsets.UTF_8);
        } catch (IllegalArgumentException e) {
            return reject(response);
        }
        int colon = decoded.indexOf(':');
        if (colon < 0) return reject(response);
        String user = decoded.substring(0, colon);
        String pass = decoded.substring(colon + 1);
        if (!constantTimeEquals(user, expectedUser) || !constantTimeEquals(pass, expectedPass)) {
            return reject(response);
        }
        return true;
    }

    @Override
    public void afterHandshake(ServerHttpRequest request, ServerHttpResponse response,
                               WebSocketHandler wsHandler, Exception exception) {
    }

    private boolean reject(ServerHttpResponse response) {
        response.setStatusCode(HttpStatus.UNAUTHORIZED);
        response.getHeaders().add("WWW-Authenticate", "Basic realm=\"stats\"");
        return false;
    }

    private static boolean constantTimeEquals(String a, String b) {
        byte[] ab = a.getBytes(StandardCharsets.UTF_8);
        byte[] bb = b.getBytes(StandardCharsets.UTF_8);
        if (ab.length != bb.length) return false;
        int r = 0;
        for (int i = 0; i < ab.length; i++) r |= ab[i] ^ bb[i];
        return r == 0;
    }
}
