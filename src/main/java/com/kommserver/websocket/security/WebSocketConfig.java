package com.kommserver.websocket.security;

import com.kommserver.sfu.LiveKitSignalProxy;
import com.kommserver.websocket.SerializedSendHandler;
import com.kommserver.websocket.managers.ClientSessionManager;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.socket.config.annotation.*;
import org.springframework.web.socket.server.standard.ServletServerContainerFactoryBean;

/**
 * Registers a single {@code /ws} endpoint — the server-side mirror of the
 * client's {@code InstallationWsClient} which also connects to {@code /ws}.
 * <p>
 * Authentication is handled by {@link AuthHandshakeInterceptor} before the
 * connection is fully established, so no path variables or per-feature
 * endpoints are needed here.
 */
@Configuration
@EnableWebSocket
@RequiredArgsConstructor
public class WebSocketConfig implements WebSocketConfigurer {

    private final ClientSessionManager clientSessionManager;
    private final AuthHandshakeInterceptor authHandshakeInterceptor;
    private final LiveKitSignalProxy liveKitSignalProxy;

    @Override
    public void registerWebSocketHandlers(WebSocketHandlerRegistry registry) {
        registry.addHandler(new SerializedSendHandler(clientSessionManager), "/ws")
                .addInterceptors(authHandshakeInterceptor)
                .setAllowedOrigins("*");

        // LiveKit signaling, relayed to the loopback-only SFU. No app auth here: the
        // LiveKit join token in the query string is the credential, checked by LiveKit.
        registry.addHandler(liveKitSignalProxy, LiveKitSignalProxy.PATH)
                .addInterceptors(liveKitSignalProxy)
                .setAllowedOrigins("*");
    }

    @Bean
    public ServletServerContainerFactoryBean createWebSocketContainer() {
        ServletServerContainerFactoryBean container = new ServletServerContainerFactoryBean();
        // Tomcat allocates this buffer in full for every connection, at two bytes a character, so it is sized for
        // what clients really send: at most a 50,000-character code message, about 300,000 characters once
        // JSON-escaped. Files are uploaded over HTTP, never through here, and outgoing messages are not limited by it.
        container.setMaxTextMessageBufferSize(512 * 1024);
        // LiveKit signaling is binary protobuf; SDP offers with several video codecs, and
        // join responses in busy rooms, outgrow Tomcat's 8 KB default.
        container.setMaxBinaryMessageBufferSize(1024 * 1024);
        return container;
    }
}