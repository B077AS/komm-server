package com.kommserver.websocket.handlers.auth;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.kommserver.service.auth.DeviceKeyVerifier;
import com.kommserver.websocket.interfaces.HubInboundMessageHandler;
import com.kommserver.websocket.messages.WsMessageType;
import com.kommserver.websocket.messages.payloads.auth.DeviceKeyCheckResponsePayload;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class DeviceKeyCheckResponseHandler implements HubInboundMessageHandler {

    private final Gson gson;
    private final DeviceKeyVerifier deviceKeyVerifier;

    @Override
    public WsMessageType getType() {
        return WsMessageType.DEVICE_KEY_CHECK_RESPONSE;
    }

    @Override
    public void handle(JsonObject payload) {
        DeviceKeyCheckResponsePayload response = gson.fromJson(payload, DeviceKeyCheckResponsePayload.class);
        deviceKeyVerifier.complete(response.getCorrelationId(), response.isValid());
    }
}
