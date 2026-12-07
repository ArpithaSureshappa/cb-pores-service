package com.igot.cb.contentpartner.service.impl;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.igot.cb.pores.Service.OutboundRequestHandlerServiceImpl;
import com.igot.cb.pores.util.CbServerProperties;
import com.igot.cb.pores.util.Constants;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class LtiKeycloakClientSyncTest {

    @Mock
    private CbServerProperties cbServerProperties;
    @Mock
    private OutboundRequestHandlerServiceImpl outboundRequestHandlerService;

    private final ObjectMapper mapper = new ObjectMapper();
    private LtiKeycloakClientSync sync;

    private static final String PARTNER_CODE = "IGOT-COURSERA-TJTOC";

    @BeforeEach
    void setUp() {
        sync = new LtiKeycloakClientSync(cbServerProperties, outboundRequestHandlerService);
    }

    private ObjectNode partnerData(String protocol, ObjectNode ltiConfiguration) {
        ObjectNode data = mapper.createObjectNode();
        data.put(Constants.PROTOCOL, protocol);
        if (ltiConfiguration != null) {
            data.set(Constants.LTI_CONFIGURATION, ltiConfiguration);
        }
        return data;
    }

    private ObjectNode ltiConfig(String clientId, String deepLinkingUrl, String redirectLaunchUrl, String jwksUrl) {
        ObjectNode node = mapper.createObjectNode();
        node.put(Constants.LTI_CLIENT_ID, clientId);
        node.put(Constants.LTI_DEEP_LINKING_URL, deepLinkingUrl);
        node.put(Constants.LTI_REDIRECT_LAUNCH_URL, redirectLaunchUrl);
        node.put(Constants.LTI_TOOL_PUBLIC_JWKS_URL, jwksUrl);
        return node;
    }

    @Test
    void skipsNonLtiProtocol() {
        ObjectNode existing = partnerData("SAML", null);
        ObjectNode incoming = partnerData("SAML", null);

        assertTrue(sync.upsertIfLtiConfigChanged(PARTNER_CODE, existing, incoming));
        verifyNoInteractions(outboundRequestHandlerService);
    }

    @Test
    void skipsWhenNothingChanged() {
        ObjectNode config = ltiConfig("client-1", "https://a.com/dl", "https://a.com/launch", "https://a.com/jwks.json");
        ObjectNode existing = partnerData("LTI", config.deepCopy());
        ObjectNode incoming = partnerData("LTI", config.deepCopy());

        assertTrue(sync.upsertIfLtiConfigChanged(PARTNER_CODE, existing, incoming));
        verifyNoInteractions(outboundRequestHandlerService);
    }

    @Test
    void callsUpsertWhenClientIdChanges() {
        ObjectNode existing = partnerData("LTI",
                ltiConfig("client-old", "https://a.com/dl", "https://a.com/launch", "https://a.com/jwks.json"));
        ObjectNode incoming = partnerData("LTI",
                ltiConfig("client-new", "https://a.com/dl", "https://a.com/launch", "https://a.com/jwks.json"));

        when(cbServerProperties.getCiosContentServiceHost()).thenReturn("http://cios-host");
        when(cbServerProperties.getCiosLtiUpsertApiPath()).thenReturn("/sso/lti/upsert/");
        when(outboundRequestHandlerService.fetchResultUsingPost(anyString(), any()))
                .thenReturn(Map.of(Constants.RESPONSE_CODE, "OK"));

        assertTrue(sync.upsertIfLtiConfigChanged(PARTNER_CODE, existing, incoming));
        verify(outboundRequestHandlerService).fetchResultUsingPost(
                "http://cios-host/sso/lti/upsert/" + PARTNER_CODE, incoming.get(Constants.LTI_CONFIGURATION));
    }

    @Test
    void callsUpsertWhenNoExistingLtiConfiguration() {
        ObjectNode existing = partnerData("LTI", null);
        ObjectNode incoming = partnerData("LTI",
                ltiConfig("client-1", "https://a.com/dl", "https://a.com/launch", "https://a.com/jwks.json"));

        when(cbServerProperties.getCiosContentServiceHost()).thenReturn("http://cios-host");
        when(cbServerProperties.getCiosLtiUpsertApiPath()).thenReturn("/sso/lti/upsert/");
        when(outboundRequestHandlerService.fetchResultUsingPost(anyString(), any()))
                .thenReturn(Map.of(Constants.RESPONSE_CODE, "OK"));

        assertTrue(sync.upsertIfLtiConfigChanged(PARTNER_CODE, existing, incoming));
        verify(outboundRequestHandlerService).fetchResultUsingPost(anyString(), any());
    }

    @Test
    void returnsFalseWhenUpsertFails() {
        ObjectNode existing = partnerData("LTI",
                ltiConfig("client-old", "https://a.com/dl", "https://a.com/launch", "https://a.com/jwks.json"));
        ObjectNode incoming = partnerData("LTI",
                ltiConfig("client-new", "https://a.com/dl", "https://a.com/launch", "https://a.com/jwks.json"));

        when(cbServerProperties.getCiosContentServiceHost()).thenReturn("http://cios-host");
        when(cbServerProperties.getCiosLtiUpsertApiPath()).thenReturn("/sso/lti/upsert/");
        when(outboundRequestHandlerService.fetchResultUsingPost(anyString(), any()))
                .thenReturn(Map.of(Constants.RESPONSE_CODE, "CLIENT_ERROR"));

        assertFalse(sync.upsertIfLtiConfigChanged(PARTNER_CODE, existing, incoming));
    }

    @Test
    void skipsOnlyLicenseConsumedCountChange() {
        ObjectNode config = ltiConfig("client-1", "https://a.com/dl", "https://a.com/launch", "https://a.com/jwks.json");
        ObjectNode existing = partnerData("LTI", config.deepCopy());
        existing.put(Constants.LICENCE_CONSUMED_COUNT, 5);
        ObjectNode incoming = partnerData("LTI", config.deepCopy());
        incoming.put(Constants.LICENCE_CONSUMED_COUNT, 6);

        assertTrue(sync.upsertIfLtiConfigChanged(PARTNER_CODE, existing, incoming));
        verifyNoInteractions(outboundRequestHandlerService);
    }
}
