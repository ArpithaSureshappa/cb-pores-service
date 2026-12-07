package com.igot.cb.contentpartner.service.impl;

import com.fasterxml.jackson.databind.JsonNode;
import com.igot.cb.pores.Service.OutboundRequestHandlerServiceImpl;
import com.igot.cb.pores.util.CbServerProperties;
import com.igot.cb.pores.util.Constants;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.Map;


@Component
@Slf4j
public class LtiKeycloakClientSync {

    private static final String[] WATCHED_FIELDS = {
            Constants.LTI_CLIENT_ID, Constants.LTI_DEEP_LINKING_URL,
            Constants.LTI_REDIRECT_LAUNCH_URL, Constants.LTI_TOOL_PUBLIC_JWKS_URL
    };

    private final CbServerProperties cbServerProperties;
    private final OutboundRequestHandlerServiceImpl outboundRequestHandlerService;

    public LtiKeycloakClientSync(CbServerProperties cbServerProperties,
                                 OutboundRequestHandlerServiceImpl outboundRequestHandlerService) {
        this.cbServerProperties = cbServerProperties;
        this.outboundRequestHandlerService = outboundRequestHandlerService;
    }

    /**
     * @return false when the Keycloak upsert is needed but fails, so the update is refused
     */
    public boolean upsertIfLtiConfigChanged(String partnerId, JsonNode existingData, JsonNode incomingData) {
        if (!Constants.PROTOCOL_LTI.equals(incomingData.path(Constants.PROTOCOL).asText())) {
            return true;
        }
        JsonNode incomingConfig = incomingData.path(Constants.LTI_CONFIGURATION);
        if (!incomingConfig.isObject() || !hasChangedField(incomingConfig, existingData.path(Constants.LTI_CONFIGURATION))) {
            return true;
        }
        String url = cbServerProperties.getCiosContentServiceHost() + cbServerProperties.getCiosLtiUpsertApiPath() + partnerId;
        Object upsertResponse = outboundRequestHandlerService.fetchResultUsingPost(url, incomingConfig);
        if (upsertResponse instanceof Map<?, ?> responseMap
                && Constants.OK.equalsIgnoreCase(String.valueOf(responseMap.get(Constants.RESPONSE_CODE)))) {
            return true;
        }
        log.error("Failed to upsert LTI Keycloak client for partnerId: {}, response: {}", partnerId, upsertResponse);
        return false;
    }

    private boolean hasChangedField(JsonNode incomingConfig, JsonNode existingConfig) {
        if (!existingConfig.isObject()) {
            return true;
        }
        for (String field : WATCHED_FIELDS) {
            if (!incomingConfig.path(field).asText("").equals(existingConfig.path(field).asText(""))) {
                return true;
            }
        }
        return false;
    }
}
