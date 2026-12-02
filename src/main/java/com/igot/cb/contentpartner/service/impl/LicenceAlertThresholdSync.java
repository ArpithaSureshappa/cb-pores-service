package com.igot.cb.contentpartner.service.impl;

import com.fasterxml.jackson.databind.JsonNode;
import com.igot.cb.pores.Service.OutboundRequestHandlerServiceImpl;
import com.igot.cb.pores.util.CbServerProperties;
import com.igot.cb.pores.util.Constants;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.Map;

/**
 * When a provider update changes the Over All Limit, its licence alert sent flags are recalculated
 * for the limit being saved (cb-ext-course-service): after an increase a threshold above the
 * consumption is emailed again when reached, after a decrease a threshold already reached is
 * marked sent without an email. Used by the provider updates (v1 and v2) before the provider is saved.
 */
@Component
@Slf4j
public class LicenceAlertThresholdSync {

    private final CbServerProperties cbServerProperties;
    private final OutboundRequestHandlerServiceImpl outboundRequestHandlerService;

    public LicenceAlertThresholdSync(CbServerProperties cbServerProperties,
                                     OutboundRequestHandlerServiceImpl outboundRequestHandlerService) {
        this.cbServerProperties = cbServerProperties;
        this.outboundRequestHandlerService = outboundRequestHandlerService;
    }

    /**
     * A missing value in the request keeps the stored one. A failed sync is only logged, so the
     * update is never refused for it.
     */
    public void syncIfLimitChanged(String partnerId, JsonNode existingData, JsonNode incomingData) {
        long oldLimit = existingData.path(Constants.OVER_ALL_LIMIT).asLong(0);
        long newLimit = incomingData.path(Constants.OVER_ALL_LIMIT).asLong(oldLimit);
        if (newLimit == oldLimit) {
            return;
        }
        Map<String, Object> request = new HashMap<>();
        request.put(Constants.PARTNER_ID, partnerId);
        request.put(Constants.OVER_ALL_LIMIT, newLimit);
        String url = cbServerProperties.getCbExtCourseServiceHost() + cbServerProperties.getProviderLicenceAlertSyncPath();
        Object syncResponse = outboundRequestHandlerService.fetchResultUsingPost(url, request);
        if (!(syncResponse instanceof Map<?, ?> responseMap
                && Constants.OK.equalsIgnoreCase(String.valueOf(responseMap.get(Constants.RESPONSE_CODE))))) {
            log.error("Failed to sync licence alert thresholds for partnerId: {}, response: {}", partnerId, syncResponse);
        }
    }
}
