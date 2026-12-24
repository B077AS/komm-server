package com.kommserver.websocket.security;

import com.kommserver.websocket.PartialMessageHandler;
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

    /** The largest thing clients send is a 50,000-character code message, about 300,000 characters once JSON-escaped. */
    private static final int MAX_CLIENT_MESSAGE_CHARS = 512 * 1024;

    /** LiveKit signaling: SDP offers with several video codecs are the largest messages. */
    private static final int MAX_SIGNAL_MESSAGE_BYTES = 1024 * 1024;

    private final ClientSessionManager clientSessionManager;
    private final AuthHandshakeInterceptor authHandshakeInterceptor;
    private final LiveKitSignalProxy liveKitSignalProxy;

    @Override
    public void registerWebSocketHandlers(WebSocketHandlerRegistry registry) {
        registry.addHandler(new SerializedSendHandler(
                        new PartialMessageHandler(clientSessionManager, MAX_CLIENT_MESSAGE_CHARS)), "/ws")
                .addInterceptors(authHandshakeInterceptor)
                .setAllowedOrigins("*");

        // LiveKit signaling, relayed to the loopback-only SFU. No app auth here: the
        // LiveKit join token in the query string is the credential, checked by LiveKit.
        registry.addHandler(new PartialMessageHandler(liveKitSignalProxy, MAX_SIGNAL_MESSAGE_BYTES), LiveKitSignalProxy.PATH)
                .addInterceptors(liveKitSignalProxy)
                .setAllowedOrigins("*");
    }

    @Bean
    public ServletServerContainerFactoryBean createWebSocketContainer() {
        ServletServerContainerFactoryBean container = new ServletServerContainerFactoryBean();
        // Tomcat allocates both buffers in full for every connection (the text one at two bytes a character), and a
        // voice user has two connections. This is only the size of one piece, not of the largest message, which
        // PartialMessageHandler limits per endpoint.
        container.setMaxTextMessageBufferSize(16 * 1024);
        container.setMaxBinaryMessageBufferSize(16 * 1024);
        return container;
    }
}