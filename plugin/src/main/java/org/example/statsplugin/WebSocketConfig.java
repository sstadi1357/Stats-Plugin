package org.example.statsplugin;

import org.springframework.context.annotation.Configuration;
import org.springframework.web.socket.config.annotation.EnableWebSocket;
import org.springframework.web.socket.config.annotation.WebSocketConfigurer;
import org.springframework.web.socket.config.annotation.WebSocketHandlerRegistry;

@Configuration
@EnableWebSocket
public class WebSocketConfig implements WebSocketConfigurer {

    private final StatsBroadcaster broadcaster;
    private final BasicAuthHandshakeInterceptor authInterceptor;

    public WebSocketConfig(StatsBroadcaster broadcaster, BasicAuthHandshakeInterceptor authInterceptor) {
        this.broadcaster = broadcaster;
        this.authInterceptor = authInterceptor;
    }

    @Override
    public void registerWebSocketHandlers(WebSocketHandlerRegistry registry) {
        registry.addHandler(broadcaster, "/ws/stats")
                .addInterceptors(authInterceptor)
                .setAllowedOriginPatterns("*");
    }
}
