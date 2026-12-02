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
import org.springframework.http.HttpStatus;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class LicenceAlertThresholdSyncTest {

    private static final String URL = "http://ext-course/notification/sync";

    @Mock
    private CbServerProperties cbServerProperties;
    @Mock
    private OutboundRequestHandlerServiceImpl outboundRequestHandlerService;

    private final ObjectMapper mapper = new ObjectMapper();
    private LicenceAlertThresholdSync sync;

    @BeforeEach
    void setUp() {
        sync = new LicenceAlertThresholdSync(cbServerProperties, outboundRequestHandlerService);
        lenient().when(cbServerProperties.getCbExtCourseServiceHost()).thenReturn("http://ext-course");
        lenient().when(cbServerProperties.getProviderLicenceAlertSyncPath()).thenReturn("/notification/sync");
    }

    private ObjectNode partnerData(Integer overAllLimit) {
        ObjectNode data = mapper.createObjectNode();
        if (overAllLimit != null) {
            data.put(Constants.OVER_ALL_LIMIT, overAllLimit);
        }
        return data;
    }

    private void verifySyncRequest(long overAllLimit) {
        verify(outboundRequestHandlerService).fetchResultUsingPost(URL,
                Map.of(Constants.PARTNER_ID, "p1", Constants.OVER_ALL_LIMIT, overAllLimit));
    }

    @Test
    void limitIncreased_syncsToTheNewLimit() {
        when(outboundRequestHandlerService.fetchResultUsingPost(eq(URL), any()))
                .thenReturn(Map.of(Constants.RESPONSE_CODE, Constants.OK));

        sync.syncIfLimitChanged("p1", partnerData(5), partnerData(8));

        verifySyncRequest(8L);
    }

    @Test
    void limitDecreased_syncsToTheNewLimit() {
        when(outboundRequestHandlerService.fetchResultUsingPost(eq(URL), any()))
                .thenReturn(Map.of(Constants.RESPONSE_CODE, "ok"));

        sync.syncIfLimitChanged("p1", partnerData(100), partnerData(50));

        verifySyncRequest(50L);
    }

    @Test
    void limitSetForTheFirstTime_syncs() {
        sync.syncIfLimitChanged("p1", partnerData(null), partnerData(20));

        verifySyncRequest(20L);
    }

    @Test
    void noSync_whenTheLimitIsUnchangedOrLeftOut() {
        sync.syncIfLimitChanged("p1", partnerData(100), partnerData(100));
        sync.syncIfLimitChanged("p1", partnerData(100), partnerData(null));

        verifyNoInteractions(outboundRequestHandlerService);
    }

    @Test
    void failedSync_isOnlyLogged() {
        when(outboundRequestHandlerService.fetchResultUsingPost(eq(URL), any()))
                .thenReturn(Map.of(Constants.RESPONSE_CODE, HttpStatus.INTERNAL_SERVER_ERROR.name()));

        assertDoesNotThrow(() -> sync.syncIfLimitChanged("p1", partnerData(5), partnerData(8)));
        assertDoesNotThrow(() -> sync.syncIfLimitChanged("p1", partnerData(8), partnerData(10)));
    }
}
