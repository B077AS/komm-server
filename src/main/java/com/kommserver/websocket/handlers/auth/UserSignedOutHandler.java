package com.kommserver.websocket.handlers.auth;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.kommserver.security.SessionStore;
import com.kommserver.websocket.interfaces.HubInboundMessageHandler;
import com.kommserver.websocket.messages.WsMessageType;
import com.kommserver.websocket.messages.payloads.auth.UserSignedOutPayload;
import com.kommserver.websocket.senders.ClientMessageSender;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** The hub signed one device of the account out, or all of them. */
@Component
@RequiredArgsConstructor
public class UserSignedOutHandler implements HubInboundMessageHandler {

    private final Gson gson;
    private final SessionStore sessionStore;
    private final ClientMessageSender clientMessageSender;

    @Override
    public WsMessageType getType() {
        return WsMessageType.USER_SIGNED_OUT;
    }

    @Override
    public void handle(JsonObject payload) {
        UserSignedOutPayload data = gson.fromJson(payload, UserSignedOutPayload.class);
        sessionStore.endUser(data.getUserId(), data.getPublicKey())
                .forEach(serverId -> clientMessageSender.closeUserSession(serverId, data.getUserId()));
    }
}
