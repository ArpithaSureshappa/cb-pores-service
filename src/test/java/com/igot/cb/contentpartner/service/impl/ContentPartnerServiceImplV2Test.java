package com.igot.cb.contentpartner.service.impl;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.igot.cb.contentpartner.entity.ContentPartnerEntity;
import com.igot.cb.contentpartner.repository.ContentPartnerRepository;
import com.igot.cb.pores.cache.CacheService;
import com.igot.cb.pores.elasticsearch.dto.SearchResult;
import com.igot.cb.pores.elasticsearch.service.EsUtilService;
import com.igot.cb.pores.exceptions.CustomException;
import com.igot.cb.pores.util.ApiResponse;
import com.igot.cb.pores.util.CbServerProperties;
import com.igot.cb.pores.util.Constants;
import com.igot.cb.pores.util.PayloadValidation;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.test.util.ReflectionTestUtils;

import java.security.SecureRandom;
import java.sql.Timestamp;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class ContentPartnerServiceImplV2Test {

    private static final String V2_SCHEMA = "/payloadValidation/contentProviderValidationV2Update.json";
    private static final String V2_CREATE_SCHEMA = "/payloadValidation/contentProviderValidationV2Create.json";
    private static final String ES_PATH = "/EsFieldsmapping/cpEsRequiredFieldsJsonFilePath.json";
    private static final String LTI_VERSION = "1.3";
    private static final String LTI_ISSUER = "https://tool.example.com";
    /** The client id the user types in; it is stored as sent. */
    private static final String USER_CLIENT_ID = "tool-client-id";
    /** The partner code carried by storedLegacyData(); the LTI deploymentId must equal it. */
    private static final String STORED_PARTNER_CODE = "IGOT-OLD-ABCDE";

    @Mock
    private PayloadValidation payloadValidation;
    @Mock
    private ContentPartnerRepository entityRepository;
    @Mock
    private EsUtilService esUtilService;
    @Mock
    private CacheService cacheService;
    @Mock
    private RedisTemplate<String, SearchResult> redisTemplate;
    @Mock
    private CbServerProperties cbServerProperties;
    @Mock
    private SecureRandom secureRandom;
    @Mock
    private UserGroupLicenceRebalancer userGroupLicenceRebalancer;
    @Mock
    private LicenceAlertThresholdSync licenceAlertThresholdSync;
    @Mock
    private LtiKeycloakClientSync ltiKeycloakClientSync;

    private final ObjectMapper mapper = new ObjectMapper();
    private ContentPartnerServiceImplV2 service;

    @BeforeEach
    void setUp() {
        service = new ContentPartnerServiceImplV2(payloadValidation, entityRepository, mapper, esUtilService,
                cacheService, redisTemplate, cbServerProperties, secureRandom, userGroupLicenceRebalancer,
                licenceAlertThresholdSync, ltiKeycloakClientSync);
        lenient().when(cbServerProperties.getContentPartnerV2ValidationSchemaPath()).thenReturn(V2_SCHEMA);
        lenient().when(cbServerProperties.getContentPartnerV2CreateValidationSchemaPath()).thenReturn(V2_CREATE_SCHEMA);
        lenient().when(cbServerProperties.getElasticContentJsonPath()).thenReturn(ES_PATH);
        lenient().when(cbServerProperties.getContentPartnerSearchCacheKey()).thenReturn(Constants.JWT_SECRET_KEY);
        lenient().when(cbServerProperties.getLtiVersion()).thenReturn(LTI_VERSION);
        lenient().when(cbServerProperties.getLtiToolIssuer()).thenReturn(LTI_ISSUER);
        lenient().when(cbServerProperties.getPartnerCodeChar()).thenReturn("ABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789");
        lenient().when(cbServerProperties.getPartnerCodeMaxAttempts()).thenReturn(20);
        lenient().when(cbServerProperties.getPartnerCodeLength()).thenReturn(5);
        lenient().when(secureRandom.nextInt(anyInt())).thenReturn(0);
        lenient().when(entityRepository.findByPartnerCode(anyString())).thenReturn(Optional.empty());
        lenient().when(entityRepository.findByContentPartnerName(anyString())).thenReturn(Optional.empty());
        lenient().when(entityRepository.save(any(ContentPartnerEntity.class))).thenAnswer(inv -> inv.getArgument(0));
        lenient().when(userGroupLicenceRebalancer.rebalanceIfNeeded(anyString(), any(), any())).thenReturn(true);
        lenient().when(ltiKeycloakClientSync.upsertIfLtiConfigChanged(anyString(), any(), any())).thenReturn(true);
    }

    // ---------- helpers ----------

    /**
     * What a client sends: the endpoint URLs and the client id the user entered.
     */
    private ObjectNode ltiConfig() {
        ObjectNode lti = mapper.createObjectNode();
        lti.put("clientId", USER_CLIENT_ID);
        lti.put("toolPublicJwksUrl", "https://provider.example.com/.well-known/jwks.json");
        lti.put("oidcLoginInitiationUrl", "https://provider.example.com/login");
        lti.put("redirectLaunchUrl", "https://provider.example.com/launch");
        lti.put("deepLinkingUrl", "https://provider.example.com/deep-link");
        return lti;
    }

    /**
     * What must be stored: the request (URLs and client id) plus the three server-managed values (the deploymentId is
     * the stored partner code, the version and issuer come from configuration).
     */
    private ObjectNode completedLtiConfig() {
        ObjectNode lti = ltiConfig();
        lti.put("ltiVersion", LTI_VERSION);
        lti.put("toolIssuer", LTI_ISSUER);
        lti.put("deploymentId", STORED_PARTNER_CODE);
        return lti;
    }

    private ObjectNode createRequest(String name) {
        ObjectNode node = mapper.createObjectNode();
        node.put(Constants.CONTENT_PARTNER_NAME, name);
        node.put("websiteUrl", "https://example.com");
        return node;
    }

    private ObjectNode updateRequest(ObjectNode data) {
        ObjectNode request = mapper.createObjectNode();
        request.put(Constants.ID, "id-123");
        request.set(Constants.DATA, data);
        return request;
    }

    private ContentPartnerEntity storedPartner(ObjectNode data) {
        ContentPartnerEntity entity = new ContentPartnerEntity();
        entity.setId("id-123");
        entity.setCreatedOn(new Timestamp(System.currentTimeMillis() - 10_000));
        entity.setData(data);
        return entity;
    }

    private ObjectNode storedLegacyData() {
        ObjectNode data = mapper.createObjectNode();
        data.put(Constants.PARTNERCODE, STORED_PARTNER_CODE);
        data.put("websiteUrl", "https://old.example.com");
        data.put("description", "old description");
        return data;
    }

    private ObjectNode storedLtiData() {
        ObjectNode data = storedLegacyData();
        data.put(Constants.PROTOCOL, "LTI");
        data.set(Constants.LTI_CONFIGURATION, completedLtiConfig());
        return data;
    }

    private ContentPartnerEntity captureSaved() {
        ArgumentCaptor<ContentPartnerEntity> captor = ArgumentCaptor.forClass(ContentPartnerEntity.class);
        verify(entityRepository).save(captor.capture());
        return captor.getValue();
    }

    private ApiResponse update(ContentPartnerEntity stored, ObjectNode data) {
        when(entityRepository.findById("id-123")).thenReturn(Optional.of(stored));
        return service.createOrUpdate(updateRequest(data));
    }

    // ---------- create ----------

    @Test
    void create_validatesAgainstTheV2CreateSchema() {
        service.createOrUpdate(createRequest("Lti Partner"));

        verify(payloadValidation).validatePayload(eq(V2_CREATE_SCHEMA), any(JsonNode.class));
        verify(payloadValidation, never()).validatePayload(eq(V2_SCHEMA), any(JsonNode.class));
    }

    @Test
    void create_legacyRequestWithoutProtocolIsStillAccepted() {
        ApiResponse response = service.createOrUpdate(createRequest("Legacy Partner"));

        assertEquals(HttpStatus.OK, response.getResponseCode());
        JsonNode data = captureSaved().getData();
        assertFalse(data.has(Constants.PROTOCOL));
        assertFalse(data.has(Constants.LTI_CONFIGURATION));
    }

    @Test
    void create_serverDefaultsOverrideClientValues() {
        ObjectNode request = createRequest("Lti Partner");
        request.put(Constants.PROVIDER_TYPE, "internal");
        request.put(Constants.IS_ACTIVE, false);

        service.createOrUpdate(request);

        JsonNode data = captureSaved().getData();
        assertEquals(Constants.EXTERNAL, data.path(Constants.PROVIDER_TYPE).asText());
        assertTrue(data.path(Constants.IS_ACTIVE).asBoolean());
        assertEquals(0, data.path(Constants.TOTAL_COURSES_COUNT).asInt());
        assertTrue(data.path(Constants.PROVIDER_TIPS).isArray());
        assertTrue(data.path(Constants.SEARCHTAGS).toString().contains("lti partner"));
    }

    @Test
    void create_duplicateNameReturnsBadRequestAndDoesNotPersist() {
        when(entityRepository.findByContentPartnerName("Lti Partner"))
                .thenReturn(Optional.of(new ContentPartnerEntity()));

        ApiResponse response = service.createOrUpdate(createRequest("Lti Partner"));

        assertEquals(HttpStatus.BAD_REQUEST, response.getResponseCode());
        assertEquals(Constants.CONTENT_PARTNER_NAME_ALREADY_PRESENT, response.getParams().getErrMsg());
        verify(entityRepository, never()).save(any());
        verify(esUtilService, never()).addDocument(anyString(), anyString(), anyString(), anyMap(), anyString());
    }

    @Test
    void create_schemaFailureReturnsBadRequestAndDoesNotPersist() {
        doThrow(new CustomException("Validation Error", "bad ltiConfiguration", HttpStatus.BAD_REQUEST))
                .when(payloadValidation).validatePayload(anyString(), any());

        ApiResponse response = service.createOrUpdate(createRequest("Lti Partner"));

        assertEquals(HttpStatus.BAD_REQUEST, response.getResponseCode());
        assertEquals("bad ltiConfiguration", response.getParams().getErrMsg());
        assertEquals(Constants.FAILED, response.getParams().getStatus());
        verify(entityRepository, never()).save(any());
    }

    @Test
    void create_indexesAndCachesLikeV1() {
        ApiResponse response = service.createOrUpdate(createRequest("Lti Partner"));

        assertEquals(HttpStatus.OK, response.getResponseCode());
        verify(esUtilService).addDocument(eq(Constants.CONTENT_PROVIDER_INDEX_NAME), eq(Constants.INDEX_TYPE),
                anyString(), anyMap(), eq(ES_PATH));
        verify(cacheService).putCache(anyString(), any());
    }

    // ---------- update ----------

    @Test
    void update_addsLtiConfigurationToLegacyPartnerAndKeepsOtherFields() {
        ObjectNode data = createRequest("Partner");
        data.put(Constants.PROTOCOL, "LTI");
        data.set(Constants.LTI_CONFIGURATION, ltiConfig());

        ApiResponse response = update(storedPartner(storedLegacyData()), data);

        assertEquals(HttpStatus.OK, response.getResponseCode());
        JsonNode saved = captureSaved().getData();
        assertEquals("LTI", saved.path(Constants.PROTOCOL).asText());
        assertEquals(completedLtiConfig(), saved.path(Constants.LTI_CONFIGURATION));
        assertEquals("IGOT-OLD-ABCDE", saved.path(Constants.PARTNERCODE).asText());
        assertEquals("old description", saved.path("description").asText());
        assertEquals("https://example.com", saved.path("websiteUrl").asText());
    }

    @Test
    void update_validatesTheDataFragmentAgainstV2Schema() {
        ObjectNode data = createRequest("Partner");

        update(storedPartner(storedLegacyData()), data);

        verify(payloadValidation).validatePayload(V2_SCHEMA, data);
    }

    @Test
    void update_omittedProtocolAndConfigurationArePreserved() {
        ApiResponse response = update(storedPartner(storedLtiData()), createRequest("Renamed Partner"));

        assertEquals(HttpStatus.OK, response.getResponseCode());
        JsonNode saved = captureSaved().getData();
        assertEquals("Renamed Partner", saved.path(Constants.CONTENT_PARTNER_NAME).asText());
        assertEquals("LTI", saved.path(Constants.PROTOCOL).asText());
        assertEquals(completedLtiConfig(), saved.path(Constants.LTI_CONFIGURATION));
    }

    @Test
    void update_ltiConfigurationIsReplacedNotMerged() {
        ObjectNode replacement = ltiConfig();
        replacement.put("redirectLaunchUrl", "https://provider.example.com/new-launch");
        replacement.remove("deepLinkingUrl");
        ObjectNode data = createRequest("Partner");
        data.put(Constants.PROTOCOL, "LTI");
        data.set(Constants.LTI_CONFIGURATION, replacement);

        ApiResponse response = update(storedPartner(storedLtiData()), data);

        assertEquals(HttpStatus.OK, response.getResponseCode());
        JsonNode saved = captureSaved().getData().path(Constants.LTI_CONFIGURATION);
        assertEquals("https://provider.example.com/new-launch", saved.path("redirectLaunchUrl").asText());
        assertFalse(saved.has("deepLinkingUrl"));
        assertEquals(USER_CLIENT_ID, saved.path("clientId").asText());
    }

    @Test
    void update_legacyPartnerWithoutProtocolStillUpdates() {
        ApiResponse response = update(storedPartner(storedLegacyData()), createRequest("Partner"));

        assertEquals(HttpStatus.OK, response.getResponseCode());
        assertFalse(captureSaved().getData().has(Constants.PROTOCOL));
    }

    @Test
    void update_unknownIdReturnsBadRequest() {
        when(entityRepository.findById("id-123")).thenReturn(Optional.empty());

        ApiResponse response = service.createOrUpdate(updateRequest(createRequest("Partner")));

        assertEquals(HttpStatus.BAD_REQUEST, response.getResponseCode());
        assertEquals(Constants.DATA_NOT_PRESENT, response.getParams().getErrMsg());
        verify(entityRepository, never()).save(any());
    }

    @Test
    void update_nameUsedByAnotherPartnerIsRejected() {
        ContentPartnerEntity other = new ContentPartnerEntity();
        other.setId("another-id");
        when(entityRepository.findByContentPartnerName("Partner")).thenReturn(Optional.of(other));

        ApiResponse response = update(storedPartner(storedLegacyData()), createRequest("Partner"));

        assertEquals(HttpStatus.BAD_REQUEST, response.getResponseCode());
        assertEquals(Constants.CONTENT_PARTNER_NAME_ALREADY_PRESENT, response.getParams().getErrMsg());
        verify(entityRepository, never()).save(any());
    }

    @Test
    void update_licenceTypeCannotBeChanged() {
        ObjectNode stored = storedLtiData();
        stored.put(Constants.LICENCE_TYPE, Constants.LICENCE_TYPE_USER);
        ObjectNode data = createRequest("Partner");
        data.put(Constants.LICENCE_TYPE, Constants.LICENCE_TYPE_COURSE);

        ApiResponse response = update(storedPartner(stored), data);

        assertEquals(HttpStatus.BAD_REQUEST, response.getResponseCode());
        assertEquals(Constants.LICENCE_TYPE_CANNOT_BE_CHANGED, response.getParams().getErrMsg());
        verify(entityRepository, never()).save(any());
    }

    @Test
    void update_schemaFailureReturnsReturnsBadRequestAndDoesNotPersist() {
        doThrow(new CustomException("Validation Error", "bad ltiConfiguration", HttpStatus.BAD_REQUEST))
                .when(payloadValidation).validatePayload(anyString(), any());

        ApiResponse response = service.createOrUpdate(updateRequest(createRequest("Partner")));

        assertEquals(HttpStatus.BAD_REQUEST, response.getResponseCode());
        assertEquals("bad ltiConfiguration", response.getParams().getErrMsg());
        verify(entityRepository, never()).save(any());
    }

    @Test
    void update_reindexesAndClearsCachesLikeV1() {
        update(storedPartner(storedLtiData()), createRequest("Partner"));

        verify(esUtilService).updateDocument(eq(Constants.CONTENT_PROVIDER_INDEX_NAME), eq(Constants.INDEX_TYPE),
                eq("id-123"), anyMap(), eq(ES_PATH));
        verify(cacheService).deleteCache("IGOT-OLD-ABCDE");
        verify(cacheService).deleteCache("id-123");
    }

    // ---------- server-managed LTI values ----------

    @Test
    void create_neverAppliesLtiConfiguration() {
        service.createOrUpdate(createRequest("Lti Partner"));

        assertFalse(captureSaved().getData().has(Constants.LTI_CONFIGURATION));
        verify(payloadValidation, times(1)).validatePayload(eq(V2_CREATE_SCHEMA), any(JsonNode.class));
    }

    @Test
    void update_requestCannotChangeServerManagedValues() {
        ObjectNode lti = ltiConfig();
        lti.put("clientId", "attacker-client");
        lti.put("toolIssuer", "https://attacker.example.com");
        lti.put("deploymentId", "attacker-deployment");
        ObjectNode data = createRequest("Partner");
        data.put(Constants.PROTOCOL, "LTI");
        data.set(Constants.LTI_CONFIGURATION, lti);

        ApiResponse response = update(storedPartner(storedLegacyData()), data);

        assertEquals(HttpStatus.BAD_REQUEST, response.getResponseCode());
        assertEquals("toolIssuer, deploymentId cannot be modified", response.getParams().getErrMsg());
        verify(entityRepository, never()).save(any());
    }

    @Test
    void update_urlsOnlyConfigurationForStoredLtiPartnerIsCompletedFromConfiguration() {
        ObjectNode data = createRequest("Partner");
        data.put(Constants.PROTOCOL, "LTI");
        data.set(Constants.LTI_CONFIGURATION, ltiConfig());

        ApiResponse response = update(storedPartner(storedLtiData()), data);

        assertEquals(HttpStatus.OK, response.getResponseCode());
        assertEquals(completedLtiConfig(), captureSaved().getData().path(Constants.LTI_CONFIGURATION));
    }

    @Test
    void update_ltiWithNoConfigurationAnywhereReturnsBadRequest() {
        ObjectNode data = createRequest("Partner");
        data.put(Constants.PROTOCOL, "LTI");

        ApiResponse response = update(storedPartner(storedLegacyData()), data);

        assertEquals(HttpStatus.BAD_REQUEST, response.getResponseCode());
        assertEquals(Constants.ERR_LTI_CONFIGURATION_REQUIRED, response.getParams().getErrMsg());
        verify(entityRepository, never()).save(any());
    }

    @Test
    void update_missingServerConfigurationFailsWithoutPersisting() {
        when(cbServerProperties.getLtiVersion()).thenReturn(" ");
        ObjectNode data = createRequest("Partner");
        data.put(Constants.PROTOCOL, "LTI");
        data.set(Constants.LTI_CONFIGURATION, ltiConfig());

        ApiResponse response = update(storedPartner(storedLegacyData()), data);

        assertEquals(HttpStatus.INTERNAL_SERVER_ERROR, response.getResponseCode());
        assertEquals("LTI server configuration is missing: lti.version", response.getParams().getErrMsg());
        verify(entityRepository, never()).save(any());
    }

    @Test
    void update_samlProtocolDoesNotInjectLtiConfiguration() {
        ObjectNode data = createRequest("Partner");
        data.put(Constants.PROTOCOL, "SAML");

        ApiResponse response = update(storedPartner(storedLegacyData()), data);

        assertEquals(HttpStatus.OK, response.getResponseCode());
        JsonNode saved = captureSaved().getData();
        assertEquals("SAML", saved.path(Constants.PROTOCOL).asText());
        assertFalse(saved.has(Constants.LTI_CONFIGURATION));
    }

    @Test
    void update_switchingFromLtiToSamlKeepsStoredConfigurationAsToday() {
        ObjectNode data = createRequest("Partner");
        data.put(Constants.PROTOCOL, "SAML");

        update(storedPartner(storedLtiData()), data);

        JsonNode saved = captureSaved().getData();
        assertEquals("SAML", saved.path(Constants.PROTOCOL).asText());
        assertEquals(completedLtiConfig(), saved.path(Constants.LTI_CONFIGURATION));
    }

    @Test
    void update_nonLtiRequestDoesNotReadLtiConfiguration() {
        ObjectNode data = createRequest("Partner");
        data.put(Constants.PROTOCOL, "SAML");

        ApiResponse response = update(storedPartner(storedLegacyData()), data);

        assertEquals(HttpStatus.OK, response.getResponseCode());
        verify(cbServerProperties, never()).getLtiVersion();
        verify(cbServerProperties, never()).getLtiToolIssuer();
    }

    @Test
    void update_nonLtiRequestStillCallsKeycloakSyncWhichNoOps() {
        // Protocol gating lives inside LtiKeycloakClientSync itself (see LtiKeycloakClientSyncTest), matching the
        // unconditional-call convention of userGroupLicenceRebalancer/licenceAlertThresholdSync - this just confirms
        // the wiring reaches it either way.
        ObjectNode data = createRequest("Partner");
        data.put(Constants.PROTOCOL, "SAML");

        ApiResponse response = update(storedPartner(storedLegacyData()), data);

        assertEquals(HttpStatus.OK, response.getResponseCode());
        verify(ltiKeycloakClientSync).upsertIfLtiConfigChanged(anyString(), any(), any());
    }

    @Test
    void update_keycloakSyncFailureBlocksUpdate() {
        ObjectNode data = createRequest("Partner");
        data.put(Constants.PROTOCOL, "LTI");
        data.set(Constants.LTI_CONFIGURATION, ltiConfig());
        when(ltiKeycloakClientSync.upsertIfLtiConfigChanged(anyString(), any(), any())).thenReturn(false);

        ApiResponse response = update(storedPartner(storedLtiData()), data);

        assertEquals(HttpStatus.INTERNAL_SERVER_ERROR, response.getResponseCode());
        assertEquals(Constants.LTI_KEYCLOAK_CLIENT_SYNC_FAILED, response.getParams().getErrMsg());
        verify(entityRepository, never()).save(any());
    }

    // ---------- end to end with the real V2 schema ----------

    private ContentPartnerServiceImplV2 serviceWithRealSchemaValidation() {
        return new ContentPartnerServiceImplV2(new PayloadValidation(), entityRepository, mapper, esUtilService,
                cacheService, redisTemplate, cbServerProperties, secureRandom, userGroupLicenceRebalancer,
                licenceAlertThresholdSync, ltiKeycloakClientSync);
    }

    private ObjectNode realSchemaRequest(String name) {
        ObjectNode request = createRequest(name);
        request.put("description", "Some description");
        request.put("link", "https://example.com/courses");
        return request;
    }

    @Test
    void realSchema_createWithoutProtocolIsAccepted() {
        ApiResponse response = serviceWithRealSchemaValidation().createOrUpdate(realSchemaRequest("Plain Partner"));

        assertEquals(HttpStatus.OK, response.getResponseCode());
        assertFalse(captureSaved().getData().has(Constants.PROTOCOL));
    }

    @Test
    void realSchema_createRejectsProtocolAndLtiConfiguration() {
        ObjectNode request = realSchemaRequest("Lti Partner");
        request.put(Constants.PROTOCOL, "LTI");
        request.set(Constants.LTI_CONFIGURATION, ltiConfig());

        ApiResponse response = serviceWithRealSchemaValidation().createOrUpdate(request);

        assertEquals(HttpStatus.BAD_REQUEST, response.getResponseCode());
        assertTrue(response.getParams().getErrMsg().contains("$.protocol: is not defined in the schema"));
        verify(entityRepository, never()).save(any());
    }

    @Test
    void realSchema_ltiUpdateIsAcceptedAndCompletedFromConfiguration() {
        ObjectNode data = realSchemaRequest("Partner");
        data.put(Constants.PROTOCOL, "LTI");
        data.set(Constants.LTI_CONFIGURATION, ltiConfig());
        when(entityRepository.findById("id-123")).thenReturn(Optional.of(storedPartner(storedLegacyData())));

        ApiResponse response = serviceWithRealSchemaValidation().createOrUpdate(updateRequest(data));

        assertEquals(HttpStatus.OK, response.getResponseCode());
        JsonNode lti = captureSaved().getData().path(Constants.LTI_CONFIGURATION);
        assertEquals(completedLtiConfig(), lti);
        assertEquals(8, lti.size());
    }

    @Test
    void realSchema_updateWithoutProtocolIsAcceptedAndLtiConfigurationIsNotEnriched() {
        ObjectNode data = realSchemaRequest("Partner");
        data.set(Constants.LTI_CONFIGURATION, ltiConfig());
        when(entityRepository.findById("id-123")).thenReturn(Optional.of(storedPartner(storedLegacyData())));

        ApiResponse response = serviceWithRealSchemaValidation().createOrUpdate(updateRequest(data));

        assertEquals(HttpStatus.OK, response.getResponseCode());
        JsonNode saved = captureSaved().getData();
        assertFalse(saved.has(Constants.PROTOCOL));
        assertEquals(ltiConfig(), saved.path(Constants.LTI_CONFIGURATION));
    }

    @Test
    void realSchema_updateEchoingTheStoredServerManagedValuesIsAccepted() {
        ObjectNode data = realSchemaRequest("Partner");
        data.put(Constants.PROTOCOL, "LTI");
        ObjectNode lti = completedLtiConfig();
        lti.put("ssoTestStatus", "Failed");
        lti.put("message", "The LTI tool could not recognize the platform registration.");
        ObjectNode expected = lti.deepCopy();
        data.set(Constants.LTI_CONFIGURATION, lti);
        when(entityRepository.findById("id-123")).thenReturn(Optional.of(storedPartner(storedLtiData())));

        ApiResponse response = serviceWithRealSchemaValidation().createOrUpdate(updateRequest(data));

        assertEquals(HttpStatus.OK, response.getResponseCode());
        assertEquals(expected, captureSaved().getData().path(Constants.LTI_CONFIGURATION));
    }

    @Test
    void realSchema_updateChangingClientIdIsAcceptedAndStored() {
        ObjectNode data = realSchemaRequest("Partner");
        data.put(Constants.PROTOCOL, "LTI");
        ObjectNode lti = completedLtiConfig();
        lti.put("clientId", "modified-client");
        data.set(Constants.LTI_CONFIGURATION, lti);
        when(entityRepository.findById("id-123")).thenReturn(Optional.of(storedPartner(storedLtiData())));

        ApiResponse response = serviceWithRealSchemaValidation().createOrUpdate(updateRequest(data));

        assertEquals(HttpStatus.OK, response.getResponseCode());
        assertEquals("modified-client", captureSaved().getData().path(Constants.LTI_CONFIGURATION).path("clientId").asText());
    }

    @Test
    void realSchema_ltiUpdateWithoutClientIdIsRejectedWithTheFieldName() {
        ObjectNode lti = ltiConfig();
        lti.remove("clientId");
        ObjectNode data = realSchemaRequest("Partner");
        data.put(Constants.PROTOCOL, "LTI");
        data.set(Constants.LTI_CONFIGURATION, lti);

        ApiResponse response = serviceWithRealSchemaValidation().createOrUpdate(updateRequest(data));

        assertEquals(HttpStatus.BAD_REQUEST, response.getResponseCode());
        assertTrue(response.getParams().getErrMsg().contains("$.ltiConfiguration.clientId: is missing"));
        verify(entityRepository, never()).save(any());
    }

    @Test
    void realSchema_missingLtiEndpointIsRejectedWithoutPersisting() {
        ObjectNode lti = ltiConfig();
        lti.remove("redirectLaunchUrl");
        ObjectNode data = realSchemaRequest("Partner");
        data.put(Constants.PROTOCOL, "LTI");
        data.set(Constants.LTI_CONFIGURATION, lti);

        ApiResponse response = serviceWithRealSchemaValidation().createOrUpdate(updateRequest(data));

        assertEquals(HttpStatus.BAD_REQUEST, response.getResponseCode());
        assertEquals(Constants.FAILED, response.getParams().getStatus());
        assertTrue(response.getParams().getErrMsg().contains("$.ltiConfiguration.redirectLaunchUrl: is missing"));
        verify(entityRepository, never()).save(any());
    }

    @Test
    void realSchema_samlUpdateContinuesThroughExistingFlow() {
        ObjectNode data = realSchemaRequest("Partner");
        data.put(Constants.PROTOCOL, "SAML");
        when(entityRepository.findById("id-123")).thenReturn(Optional.of(storedPartner(storedLegacyData())));

        ApiResponse response = serviceWithRealSchemaValidation().createOrUpdate(updateRequest(data));

        assertEquals(HttpStatus.OK, response.getResponseCode());
        assertEquals("SAML", captureSaved().getData().path(Constants.PROTOCOL).asText());
    }

    @Test
    void update_serverManagedValuesAreLoadedFromConfiguration() {
        ObjectNode data = createRequest("Partner");
        data.put(Constants.PROTOCOL, "LTI");
        data.set(Constants.LTI_CONFIGURATION, ltiConfig());

        update(storedPartner(storedLegacyData()), data);

        JsonNode lti = captureSaved().getData().path(Constants.LTI_CONFIGURATION);
        assertEquals(LTI_VERSION, lti.path("ltiVersion").asText());
        assertEquals(LTI_ISSUER, lti.path("toolIssuer").asText());
        assertEquals(USER_CLIENT_ID, lti.path("clientId").asText());
        assertEquals(STORED_PARTNER_CODE, lti.path("deploymentId").asText());
    }

    @Test
    void update_deploymentIdIsTheExistingPartnerCodeUnchanged() {
        String code = "IGOT-CDACTESTING-G8FLA";
        ObjectNode stored = storedLtiData();
        stored.put(Constants.PARTNERCODE, code);
        ObjectNode data = createRequest("Partner");
        data.put(Constants.PROTOCOL, "LTI");
        data.put(Constants.PARTNERCODE, code);
        data.set(Constants.LTI_CONFIGURATION, ltiConfig());

        ApiResponse response = update(storedPartner(stored), data);

        assertEquals(HttpStatus.OK, response.getResponseCode());
        JsonNode lti = captureSaved().getData().path(Constants.LTI_CONFIGURATION);
        assertEquals(code, lti.path("deploymentId").asText());
        assertEquals(LTI_VERSION, lti.path("ltiVersion").asText());
        assertEquals(LTI_ISSUER, lti.path("toolIssuer").asText());
        assertEquals(USER_CLIENT_ID, lti.path("clientId").asText());
        assertEquals(code, captureSaved().getData().path(Constants.PARTNERCODE).asText());
    }

    @Test
    void update_deploymentIdIsTheStoredCodeEvenWhenTheRequestOmitsPartnerCode() {
        ObjectNode data = createRequest("Partner");
        data.put(Constants.PROTOCOL, "LTI");
        data.set(Constants.LTI_CONFIGURATION, ltiConfig());

        ApiResponse response = update(storedPartner(storedLegacyData()), data);

        assertEquals(HttpStatus.OK, response.getResponseCode());
        JsonNode saved = captureSaved().getData();
        assertEquals(STORED_PARTNER_CODE, saved.path(Constants.LTI_CONFIGURATION).path("deploymentId").asText());
        assertEquals(STORED_PARTNER_CODE, saved.path(Constants.PARTNERCODE).asText());
    }

    @Test
    void update_modifiedPartnerCodeIsRejectedAndNeverBecomesTheDeploymentId() {
        ObjectNode stored = storedLtiData();
        ObjectNode data = createRequest("Partner");
        data.put(Constants.PROTOCOL, "LTI");
        data.put(Constants.PARTNERCODE, "IGOT-OTHER-ZZZZZ");
        data.set(Constants.LTI_CONFIGURATION, ltiConfig());
        ContentPartnerEntity entity = storedPartner(stored);

        ApiResponse response = update(entity, data);

        assertEquals(HttpStatus.BAD_REQUEST, response.getResponseCode());
        assertEquals(Constants.CONTENT_PARTNER_CODE_CANNOT_BE_CHANGED, response.getParams().getErrMsg());
        assertEquals(STORED_PARTNER_CODE, entity.getData().path(Constants.LTI_CONFIGURATION).path("deploymentId").asText());
        verifyNothingChangedAfterRejectedUpdate(entity, STORED_PARTNER_CODE);
    }

    @Test
    void update_legacyPartnerWithoutStoredCodeUsesTheRequestCodeAsDeploymentId() {
        ObjectNode stored = storedLegacyData();
        stored.remove(Constants.PARTNERCODE);
        ObjectNode data = createRequest("Partner");
        data.put(Constants.PROTOCOL, "LTI");
        data.put(Constants.PARTNERCODE, "IGOT-NEW-ABCDE");
        data.set(Constants.LTI_CONFIGURATION, ltiConfig());

        ApiResponse response = update(storedPartner(stored), data);

        assertEquals(HttpStatus.OK, response.getResponseCode());
        JsonNode saved = captureSaved().getData();
        assertEquals("IGOT-NEW-ABCDE", saved.path(Constants.PARTNERCODE).asText());
        assertEquals("IGOT-NEW-ABCDE", saved.path(Constants.LTI_CONFIGURATION).path("deploymentId").asText());
    }

    @Test
    void update_ltiPartnerWithNoPartnerCodeAnywhereIsRejectedWithoutPersisting() {
        ObjectNode stored = storedLegacyData();
        stored.remove(Constants.PARTNERCODE);
        ObjectNode data = createRequest("Partner");
        data.put(Constants.PROTOCOL, "LTI");
        data.set(Constants.LTI_CONFIGURATION, ltiConfig());

        ApiResponse response = update(storedPartner(stored), data);

        assertEquals(HttpStatus.BAD_REQUEST, response.getResponseCode());
        assertEquals(Constants.ERR_LTI_DEPLOYMENT_ID_UNAVAILABLE, response.getParams().getErrMsg());
        verify(entityRepository, never()).save(any());
    }

    @Test
    void update_nonLtiPartnerWithoutStoredCodeIsStillAcceptedAndHasNoDeploymentId() {
        ObjectNode stored = storedLegacyData();
        stored.remove(Constants.PARTNERCODE);
        ObjectNode data = createRequest("Partner");
        data.put(Constants.PROTOCOL, "SAML");

        ApiResponse response = update(storedPartner(stored), data);

        assertEquals(HttpStatus.OK, response.getResponseCode());
        assertFalse(captureSaved().getData().has(Constants.LTI_CONFIGURATION));
    }

    // ---------- immutable LTI fields: ltiVersion, toolIssuer, deploymentId (clientId is user-editable) ----------

    private ObjectNode ltiUpdateWith(ObjectNode lti) {
        ObjectNode data = createRequest("Partner");
        data.put(Constants.PROTOCOL, "LTI");
        data.set(Constants.LTI_CONFIGURATION, lti);
        return data;
    }

    private void assertLtiUpdateRejected(ObjectNode lti, String expectedMessage) {
        ContentPartnerEntity entity = storedPartner(storedLtiData());

        ApiResponse response = update(entity, ltiUpdateWith(lti));

        assertEquals(HttpStatus.BAD_REQUEST, response.getResponseCode());
        assertEquals(expectedMessage, response.getParams().getErrMsg());
        assertEquals(completedLtiConfig(), entity.getData().path(Constants.LTI_CONFIGURATION));
        verifyNothingChangedAfterRejectedUpdate(entity, STORED_PARTNER_CODE);
    }

    @Test
    void update_matchingImmutableValuesSucceedAndEditableFieldsAreUpdated() {
        ObjectNode lti = completedLtiConfig();
        lti.put("deepLinkingUrl", "https://provider.example.com/new-deep-link");
        lti.put("redirectLaunchUrl", "https://provider.example.com/new-launch");
        lti.put("toolPublicJwksUrl", "https://provider.example.com/new-jwks");
        lti.put("oidcLoginInitiationUrl", "https://provider.example.com/new-login");
        lti.put("ssoTestStatus", "Failed");
        lti.put("message", "The LTI tool could not recognize the platform registration.");
        ObjectNode data = ltiUpdateWith(lti);
        data.put("description", "A new description");

        ApiResponse response = update(storedPartner(storedLtiData()), data);

        assertEquals(HttpStatus.OK, response.getResponseCode());
        JsonNode saved = captureSaved().getData();
        JsonNode savedLti = saved.path(Constants.LTI_CONFIGURATION);
        assertEquals(USER_CLIENT_ID, savedLti.path("clientId").asText());
        assertEquals(LTI_VERSION, savedLti.path("ltiVersion").asText());
        assertEquals(LTI_ISSUER, savedLti.path("toolIssuer").asText());
        assertEquals(STORED_PARTNER_CODE, savedLti.path("deploymentId").asText());
        assertEquals("https://provider.example.com/new-deep-link", savedLti.path("deepLinkingUrl").asText());
        assertEquals("https://provider.example.com/new-launch", savedLti.path("redirectLaunchUrl").asText());
        assertEquals("https://provider.example.com/new-jwks", savedLti.path("toolPublicJwksUrl").asText());
        assertEquals("https://provider.example.com/new-login", savedLti.path("oidcLoginInitiationUrl").asText());
        assertEquals("Failed", savedLti.path("ssoTestStatus").asText());
        assertEquals("The LTI tool could not recognize the platform registration.", savedLti.path("message").asText());
        assertEquals("A new description", saved.path("description").asText());
        assertEquals(STORED_PARTNER_CODE, saved.path(Constants.PARTNERCODE).asText());
    }

    @Test
    void update_changedClientIdIsAcceptedAndStoredAsSent() {
        ObjectNode lti = completedLtiConfig();
        lti.put("clientId", "modified-client");

        ApiResponse response = update(storedPartner(storedLtiData()), ltiUpdateWith(lti));

        assertEquals(HttpStatus.OK, response.getResponseCode());
        ObjectNode expected = completedLtiConfig();
        expected.put("clientId", "modified-client");
        assertEquals(expected, captureSaved().getData().path(Constants.LTI_CONFIGURATION));
    }

    @Test
    void update_differentLtiVersionIsRejected() {
        ObjectNode lti = completedLtiConfig();
        lti.put("ltiVersion", "2.0");

        assertLtiUpdateRejected(lti, "ltiVersion cannot be modified");
    }

    @Test
    void update_differentToolIssuerIsRejected() {
        ObjectNode lti = completedLtiConfig();
        lti.put("toolIssuer", "https://other-issuer.example.com");

        assertLtiUpdateRejected(lti, "toolIssuer cannot be modified");
    }

    @Test
    void update_differentDeploymentIdIsRejected() {
        ObjectNode lti = completedLtiConfig();
        lti.put("deploymentId", "IGOT-SOMEONE-ELSE");

        assertLtiUpdateRejected(lti, "deploymentId cannot be modified");
    }

    @Test
    void update_everyDifferingImmutableFieldIsNamedInTheRejection() {
        ObjectNode lti = completedLtiConfig();
        lti.put("ltiVersion", "2.0");
        lti.put("toolIssuer", "https://other-issuer.example.com");
        lti.put("deploymentId", "IGOT-SOMEONE-ELSE");

        assertLtiUpdateRejected(lti, "ltiVersion, toolIssuer, deploymentId cannot be modified");
    }

    @Test
    void update_onlyTheDifferingFieldsAreNamedWhenOthersMatch() {
        ObjectNode lti = completedLtiConfig();
        lti.put("toolIssuer", "https://other-issuer.example.com");
        lti.put("deploymentId", "IGOT-SOMEONE-ELSE");

        assertLtiUpdateRejected(lti, "toolIssuer, deploymentId cannot be modified");
    }

    @Test
    void update_immutableComparisonIsExact() {
        for (String modified : new String[]{STORED_PARTNER_CODE.toLowerCase(), STORED_PARTNER_CODE + " ", ""}) {
            ObjectNode lti = completedLtiConfig();
            lti.put("deploymentId", modified);
            ContentPartnerEntity entity = storedPartner(storedLtiData());
            ApiResponse response = update(entity, ltiUpdateWith(lti));

            assertEquals(HttpStatus.BAD_REQUEST, response.getResponseCode(), "'" + modified + "' must be rejected");
            assertEquals("deploymentId cannot be modified", response.getParams().getErrMsg());
            verify(entityRepository, never()).save(any());
        }
    }

    @Test
    void update_omittedOrNullImmutableValuesAreAcceptedAndFilledByTheServer() {
        ObjectNode lti = ltiConfig();
        lti.putNull("deploymentId");

        ApiResponse response = update(storedPartner(storedLtiData()), ltiUpdateWith(lti));

        assertEquals(HttpStatus.OK, response.getResponseCode());
        assertEquals(completedLtiConfig(), captureSaved().getData().path(Constants.LTI_CONFIGURATION));
    }

    @Test
    void update_ltiProtocolWithoutLtiConfigurationKeepsTheStoredConfiguration() {
        ObjectNode data = createRequest("Partner");
        data.put(Constants.PROTOCOL, "LTI");

        ApiResponse response = update(storedPartner(storedLtiData()), data);

        assertEquals(HttpStatus.OK, response.getResponseCode());
        assertEquals(completedLtiConfig(), captureSaved().getData().path(Constants.LTI_CONFIGURATION));
    }

    @Test
    void update_partnerCodeStaysProtectedWhenTheLtiValuesMatch() {
        ObjectNode data = ltiUpdateWith(completedLtiConfig());
        data.put(Constants.PARTNERCODE, "IGOT-OTHER-ZZZZZ");
        ContentPartnerEntity entity = storedPartner(storedLtiData());

        ApiResponse response = update(entity, data);

        assertEquals(HttpStatus.BAD_REQUEST, response.getResponseCode());
        assertEquals(Constants.CONTENT_PARTNER_CODE_CANNOT_BE_CHANGED, response.getParams().getErrMsg());
        verifyNothingChangedAfterRejectedUpdate(entity, STORED_PARTNER_CODE);
    }

    @Test
    void update_firstTimeLtiConfigurationCannotChooseTheManagedValues() {
        ObjectNode lti = ltiConfig();
        lti.put("toolIssuer", "https://attacker.example.com");

        ApiResponse response = update(storedPartner(storedLegacyData()), ltiUpdateWith(lti));

        assertEquals(HttpStatus.BAD_REQUEST, response.getResponseCode());
        assertEquals("toolIssuer cannot be modified", response.getParams().getErrMsg());
        verify(entityRepository, never()).save(any());
    }

    @Test
    void update_firstTimeLtiConfigurationMayEchoTheManagedValues() {
        ApiResponse response = update(storedPartner(storedLegacyData()), ltiUpdateWith(completedLtiConfig()));

        assertEquals(HttpStatus.OK, response.getResponseCode());
        assertEquals(completedLtiConfig(), captureSaved().getData().path(Constants.LTI_CONFIGURATION));
    }

    @Test
    void update_echoingStaleStoredValuesIsAcceptedAndRefreshedFromTheManagedSource() {
        ObjectNode stored = storedLtiData();
        ObjectNode staleLti = (ObjectNode) stored.path(Constants.LTI_CONFIGURATION);
        staleLti.put("deploymentId", "dummy-deployment-123");
        staleLti.put("toolIssuer", "https://old-issuer.example.com");
        ObjectNode echoed = staleLti.deepCopy();

        ApiResponse response = update(storedPartner(stored), ltiUpdateWith(echoed));

        assertEquals(HttpStatus.OK, response.getResponseCode());
        JsonNode savedLti = captureSaved().getData().path(Constants.LTI_CONFIGURATION);
        assertEquals(STORED_PARTNER_CODE, savedLti.path("deploymentId").asText());
        assertEquals(LTI_ISSUER, savedLti.path("toolIssuer").asText());
    }

    @Test
    void update_nonLtiProtocolDoesNotValidateLtiConfigurationFields() {
        ObjectNode lti = completedLtiConfig();
        lti.put("clientId", "modified-client");
        ObjectNode data = createRequest("Partner");
        data.put(Constants.PROTOCOL, "SAML");
        data.set(Constants.LTI_CONFIGURATION, lti);

        ApiResponse response = update(storedPartner(storedLegacyData()), data);

        assertEquals(HttpStatus.OK, response.getResponseCode());
    }

    @Test
    void update_nullServerConfigurationFailsWithoutPersisting() {
        when(cbServerProperties.getLtiToolIssuer()).thenReturn(null);
        ObjectNode data = createRequest("Partner");
        data.put(Constants.PROTOCOL, "LTI");
        data.set(Constants.LTI_CONFIGURATION, ltiConfig());

        ApiResponse response = update(storedPartner(storedLegacyData()), data);

        assertEquals(HttpStatus.INTERNAL_SERVER_ERROR, response.getResponseCode());
        assertEquals("LTI server configuration is missing: lti.tool.issuer", response.getParams().getErrMsg());
        verify(entityRepository, never()).save(any());
    }

    @Test
    void update_nonLtiProtocolWithEmptyLtiConfigurationIsNotEnrichedOrRejected() {
        ObjectNode data = createRequest("Partner");
        data.put(Constants.PROTOCOL, "SAML");
        data.set(Constants.LTI_CONFIGURATION, mapper.createObjectNode());

        ApiResponse response = update(storedPartner(storedLegacyData()), data);

        assertEquals(HttpStatus.OK, response.getResponseCode());
        assertEquals(0, captureSaved().getData().path(Constants.LTI_CONFIGURATION).size());
    }

    @Test
    void realSchema_samlUpdateWithEmptyLtiConfigurationIsAccepted() {
        ObjectNode data = realSchemaRequest("Partner");
        data.put(Constants.PROTOCOL, "SAML");
        data.set(Constants.LTI_CONFIGURATION, mapper.createObjectNode());
        when(entityRepository.findById("id-123")).thenReturn(Optional.of(storedPartner(storedLegacyData())));

        ApiResponse response = serviceWithRealSchemaValidation().createOrUpdate(updateRequest(data));

        assertEquals(HttpStatus.OK, response.getResponseCode());
        assertFalse(captureSaved().getData().path(Constants.LTI_CONFIGURATION).has("clientId"));
    }

    @Test
    void realSchema_ltiUpdateWithoutLtiConfigurationReturnsBadRequest() {
        ObjectNode data = realSchemaRequest("Partner");
        data.put(Constants.PROTOCOL, "LTI");

        ApiResponse response = serviceWithRealSchemaValidation().createOrUpdate(updateRequest(data));

        assertEquals(HttpStatus.BAD_REQUEST, response.getResponseCode());
        assertTrue(response.getParams().getErrMsg().contains("ltiConfiguration: is missing but it is required"));
        verify(entityRepository, never()).save(any());
    }

    // ---------- search tags ----------

    private JsonNode savedSearchTags(ObjectNode request) {
        service.createOrUpdate(request);
        return captureSaved().getData().path(Constants.SEARCHTAGS);
    }

    @Test
    void searchTags_keepExistingTextTagsAndAddLowerCasedName() {
        ObjectNode request = createRequest("Lti Partner");
        request.putArray(Constants.SEARCHTAGS).add("existing").add("").add(5);

        JsonNode tags = savedSearchTags(request);

        assertEquals(2, tags.size());
        assertEquals("existing", tags.get(0).asText());
        assertEquals("lti partner", tags.get(1).asText());
    }

    @Test
    void searchTags_doNotDuplicateNameAlreadyPresent() {
        ObjectNode request = createRequest("Lti Partner");
        request.putArray(Constants.SEARCHTAGS).add("lti partner");

        JsonNode tags = savedSearchTags(request);

        assertEquals(1, tags.size());
    }

    @Test
    void searchTags_blankNameIsNotAdded() {
        ObjectNode data = createRequest("   ");

        ReflectionTestUtils.invokeMethod(service, "addSearchTags", data);

        assertEquals(0, data.path(Constants.SEARCHTAGS).size());
    }

    @Test
    void searchTags_nonArrayValueIsIgnored() {
        ObjectNode request = createRequest("Lti Partner");
        request.put(Constants.SEARCHTAGS, "not-an-array");

        JsonNode tags = savedSearchTags(request);

        assertEquals(1, tags.size());
        assertEquals("lti partner", tags.get(0).asText());
    }

    @Test
    void searchTags_missingNameAddsNothing() {
        ObjectNode data = mapper.createObjectNode();
        data.put("websiteUrl", "https://example.com");

        ReflectionTestUtils.invokeMethod(service, "addSearchTags", data);

        assertEquals(0, data.path(Constants.SEARCHTAGS).size());
    }

    @Test
    void update_searchCacheKeyIsSignedWithTheSameKeyAsV1() {
        update(storedPartner(storedLtiData()), createRequest("Partner"));

        ArgumentCaptor<String> cacheKey = ArgumentCaptor.forClass(String.class);
        verify(redisTemplate).delete(cacheKey.capture());
        // verifies with the V1 constant, so a different signing key would throw here
        com.auth0.jwt.JWT.require(com.auth0.jwt.algorithms.Algorithm.HMAC256(Constants.JWT_SECRET_KEY))
                .build().verify(cacheKey.getValue());
    }

    // ---------- create: ordering and unchanged outputs ----------

    @Test
    void create_invalidPayloadMakesNoRepositoryCalls() {
        ObjectNode request = mapper.createObjectNode();
        request.put(Constants.CONTENT_PARTNER_NAME, "Invalid Partner");

        ApiResponse response = serviceWithRealSchemaValidation().createOrUpdate(request);

        assertEquals(HttpStatus.BAD_REQUEST, response.getResponseCode());
        verify(entityRepository, never()).findByPartnerCode(anyString());
        verify(entityRepository, never()).findByContentPartnerName(anyString());
        verify(entityRepository, never()).save(any());
        verifyNoInteractions(esUtilService, cacheService);
    }

    @Test
    void realSchema_createRejectsApplicationId() {
        ObjectNode request = realSchemaRequest("Partner With Application Id");
        request.put(Constants.APPLICATION_ID, "APP-1");

        ApiResponse response = serviceWithRealSchemaValidation().createOrUpdate(request);

        assertEquals(HttpStatus.BAD_REQUEST, response.getResponseCode());
        assertTrue(response.getParams().getErrMsg().contains("$.applicationId: is not defined in the schema"));
        verify(entityRepository, never()).save(any());
    }

    @Test
    void create_duplicateNameDoesNotGeneratePartnerCode() {
        when(entityRepository.findByContentPartnerName("Existing Partner"))
                .thenReturn(Optional.of(storedPartner(storedLegacyData())));

        ApiResponse response = service.createOrUpdate(createRequest("Existing Partner"));

        assertEquals(HttpStatus.BAD_REQUEST, response.getResponseCode());
        assertEquals(Constants.CONTENT_PARTNER_NAME_ALREADY_PRESENT, response.getParams().getErrMsg());
        assertEquals(Constants.FAILED, response.getParams().getStatus());
        verify(entityRepository, never()).findByPartnerCode(anyString());
        verify(entityRepository, never()).save(any());
    }

    @Test
    void create_persistsExactServerManagedValuesAndEntityColumns() {
        ObjectNode request = createRequest("Exact Partner");

        service.createOrUpdate(request);

        ContentPartnerEntity saved = captureSaved();
        JsonNode data = saved.getData();
        String timestamp = String.valueOf(saved.getCreatedOn());
        assertEquals(saved.getId(), data.path(Constants.ID).asText());
        assertTrue(data.path(Constants.PARTNERCODE).asText().startsWith(Constants.APPLICATION_ID_PREFIX + "EXACT-"));
        assertTrue(data.path(Constants.IS_ACTIVE).asBoolean());
        assertEquals(timestamp, data.path(Constants.CREATED_ON).asText());
        assertEquals(timestamp, data.path(Constants.UPDATED_ON).asText());
        assertEquals("", data.path(Constants.DOCUMENT_UPLOADED_DATE).asText());
        assertEquals(Constants.EXTERNAL, data.path(Constants.PROVIDER_TYPE).asText());
        assertEquals(0, data.path(Constants.PROVIDER_TIPS).size());
        assertEquals("exact partner", data.path(Constants.SEARCHTAGS).get(0).asText());
        assertFalse(data.has(Constants.APPLICATION_ID));
        assertEquals(saved.getCreatedOn(), saved.getUpdatedOn());
        assertTrue(saved.getIsActive());
        assertEquals(" ", saved.getCertificateTemplateUrl());
    }

    @Test
    void create_sideEffectsRunInOrderAndCacheEqualsResponse() {
        ApiResponse response = service.createOrUpdate(createRequest("Ordered Partner"));

        org.mockito.InOrder inOrder = inOrder(entityRepository, esUtilService, cacheService, redisTemplate);
        inOrder.verify(entityRepository).save(any(ContentPartnerEntity.class));
        inOrder.verify(esUtilService).addDocument(eq(Constants.CONTENT_PROVIDER_INDEX_NAME), eq(Constants.INDEX_TYPE),
                anyString(), anyMap(), eq(ES_PATH));
        inOrder.verify(cacheService).putCache(anyString(), any());
        inOrder.verify(redisTemplate).delete(anyString());
        String savedId = captureSaved().getId();
        ArgumentCaptor<Object> cached = ArgumentCaptor.forClass(Object.class);
        verify(cacheService).putCache(eq(savedId), cached.capture());
        assertEquals(HttpStatus.OK, response.getResponseCode());
        assertSame(cached.getValue(), response.getResult());
    }

    // ---------- update: duplicate-name query is skipped only when the name is unchanged ----------

    private ObjectNode storedDataWithName(String name) {
        ObjectNode data = storedLegacyData();
        data.put(Constants.CONTENT_PARTNER_NAME, name);
        return data;
    }

    private ContentPartnerEntity partnerOwnedBy(String id) {
        ContentPartnerEntity other = new ContentPartnerEntity();
        other.setId(id);
        return other;
    }

    @Test
    void update_unchangedNameSkipsDuplicateNameQuery() {
        ObjectNode data = createRequest("Partner");
        data.put("description", "updated description");

        ApiResponse response = update(storedPartner(storedDataWithName("Partner")), data);

        assertEquals(HttpStatus.OK, response.getResponseCode());
        verify(entityRepository, never()).findByContentPartnerName(anyString());
        verify(entityRepository).save(any(ContentPartnerEntity.class));
    }

    @Test
    void update_changedNameRunsDuplicateNameQuery() {
        ApiResponse response = update(storedPartner(storedDataWithName("Old Name")), createRequest("New Name"));

        assertEquals(HttpStatus.OK, response.getResponseCode());
        verify(entityRepository).findByContentPartnerName("New Name");
        verify(entityRepository).save(any(ContentPartnerEntity.class));
    }

    @Test
    void update_changedNameOwnedByAnotherPartnerIsRejected() {
        when(entityRepository.findByContentPartnerName("Taken Name")).thenReturn(Optional.of(partnerOwnedBy("another-id")));

        ApiResponse response = update(storedPartner(storedDataWithName("Old Name")), createRequest("Taken Name"));

        assertEquals(HttpStatus.BAD_REQUEST, response.getResponseCode());
        assertEquals(Constants.CONTENT_PARTNER_NAME_ALREADY_PRESENT, response.getParams().getErrMsg());
        assertEquals(Constants.FAILED, response.getParams().getStatus());
        verify(entityRepository).findByContentPartnerName("Taken Name");
        verify(entityRepository, never()).save(any());
    }

    @Test
    void update_changedNameToUnusedNameSucceeds() {
        when(entityRepository.findByContentPartnerName("Unused Name")).thenReturn(Optional.empty());

        ApiResponse response = update(storedPartner(storedDataWithName("Old Name")), createRequest("Unused Name"));

        assertEquals(HttpStatus.OK, response.getResponseCode());
        assertEquals("Unused Name", captureSaved().getData().path(Constants.CONTENT_PARTNER_NAME).asText());
    }

    @Test
    void update_nameDifferingOnlyByCaseIsTreatedAsChanged() {
        when(entityRepository.findByContentPartnerName("partner")).thenReturn(Optional.of(partnerOwnedBy("another-id")));

        ApiResponse response = update(storedPartner(storedDataWithName("Partner")), createRequest("partner"));

        verify(entityRepository).findByContentPartnerName("partner");
        assertEquals(HttpStatus.BAD_REQUEST, response.getResponseCode());
        assertEquals(Constants.CONTENT_PARTNER_NAME_ALREADY_PRESENT, response.getParams().getErrMsg());
    }

    @Test
    void update_nameDifferingByTrailingSpaceIsTreatedAsChanged() {
        update(storedPartner(storedDataWithName("Partner")), createRequest("Partner "));

        verify(entityRepository).findByContentPartnerName("Partner ");
    }

    @Test
    void update_missingStoredNameStillRunsDuplicateNameQuery() {
        when(entityRepository.findByContentPartnerName("Partner")).thenReturn(Optional.of(partnerOwnedBy("another-id")));

        ApiResponse response = update(storedPartner(storedLegacyData()), createRequest("Partner"));

        verify(entityRepository).findByContentPartnerName("Partner");
        assertEquals(HttpStatus.BAD_REQUEST, response.getResponseCode());
        assertEquals(Constants.CONTENT_PARTNER_NAME_ALREADY_PRESENT, response.getParams().getErrMsg());
    }

    @Test
    void update_nonTextStoredNameStillRunsDuplicateNameQuery() {
        ObjectNode stored = storedLegacyData();
        stored.put(Constants.CONTENT_PARTNER_NAME, 123);

        update(storedPartner(stored), createRequest("123"));

        verify(entityRepository).findByContentPartnerName("123");
    }

    @Test
    void update_unchangedNameStillAppliesLicenceCheck() {
        ObjectNode stored = storedDataWithName("Partner");
        stored.put(Constants.LICENCE_TYPE, Constants.LICENCE_TYPE_USER);
        ObjectNode data = createRequest("Partner");
        data.put(Constants.LICENCE_TYPE, Constants.LICENCE_TYPE_COURSE);

        ApiResponse response = update(storedPartner(stored), data);

        assertEquals(HttpStatus.BAD_REQUEST, response.getResponseCode());
        assertEquals(Constants.LICENCE_TYPE_CANNOT_BE_CHANGED, response.getParams().getErrMsg());
        verify(entityRepository, never()).findByContentPartnerName(anyString());
    }

    @Test
    void update_ltiConfigurationKeepsSsoTestStatusAndMessageAlongsideServerManagedValues() {
        ObjectNode data = createRequest("Partner");
        data.put(Constants.PROTOCOL, "LTI");
        ObjectNode lti = ltiConfig();
        lti.put("ssoTestStatus", "SUCCESS");
        lti.put("message", "All checks passed");
        data.set(Constants.LTI_CONFIGURATION, lti);

        ApiResponse response = update(storedPartner(storedDataWithName("Partner")), data);

        assertEquals(HttpStatus.OK, response.getResponseCode());
        ObjectNode expected = completedLtiConfig();
        expected.put("ssoTestStatus", "SUCCESS");
        expected.put("message", "All checks passed");
        assertEquals(expected, captureSaved().getData().path(Constants.LTI_CONFIGURATION));
    }

    @Test
    void update_unchangedNameStillAppliesLtiConfiguration() {
        ObjectNode data = createRequest("Partner");
        data.put(Constants.PROTOCOL, "LTI");
        data.set(Constants.LTI_CONFIGURATION, ltiConfig());

        ApiResponse response = update(storedPartner(storedDataWithName("Partner")), data);

        assertEquals(HttpStatus.OK, response.getResponseCode());
        assertEquals(completedLtiConfig(), captureSaved().getData().path(Constants.LTI_CONFIGURATION));
        verify(entityRepository, never()).findByContentPartnerName(anyString());
    }

    // ---------- partnerCode immutability on update ----------

    private void verifyNothingChangedAfterRejectedUpdate(ContentPartnerEntity stored, String originalCode) {
        verify(entityRepository, never()).save(any(ContentPartnerEntity.class));
        verifyNoInteractions(esUtilService, cacheService, redisTemplate);
        assertEquals(originalCode, stored.getData().path(Constants.PARTNERCODE).asText());
    }

    @Test
    void update_samePartnerCodeIsAccepted() {
        ObjectNode data = createRequest("Partner");
        data.put(Constants.PARTNERCODE, "IGOT-OLD-ABCDE");

        ApiResponse response = update(storedPartner(storedDataWithName("Partner")), data);

        assertEquals(HttpStatus.OK, response.getResponseCode());
        assertEquals("IGOT-OLD-ABCDE", captureSaved().getData().path(Constants.PARTNERCODE).asText());
    }

    @Test
    void update_differentPartnerCodeIsRejectedAndNothingIsTouched() {
        ContentPartnerEntity stored = storedPartner(storedDataWithName("Partner"));
        ObjectNode data = createRequest("Partner");
        data.put(Constants.PARTNERCODE, "IGOT-TESTINGLTI-OGDTD");

        ApiResponse response = update(stored, data);

        assertEquals(HttpStatus.BAD_REQUEST, response.getResponseCode());
        assertEquals(Constants.FAILED, response.getParams().getStatus());
        assertEquals("Content partnerCode cannot be changed", response.getParams().getErrMsg());
        verifyNothingChangedAfterRejectedUpdate(stored, "IGOT-OLD-ABCDE");
    }

    @Test
    void update_partnerCodeComparisonIsCaseSensitiveAndExact() {
        for (String attempt : new String[]{"igot-old-abcde", "IGOT-OLD-ABCDE ", ""}) {
            ContentPartnerEntity stored = storedPartner(storedDataWithName("Partner"));
            ObjectNode data = createRequest("Partner");
            data.put(Constants.PARTNERCODE, attempt);

            ApiResponse response = update(stored, data);

            assertEquals(HttpStatus.BAD_REQUEST, response.getResponseCode(), "attempt: '" + attempt + "'");
            assertEquals(Constants.CONTENT_PARTNER_CODE_CANNOT_BE_CHANGED, response.getParams().getErrMsg());
        }
        verify(entityRepository, never()).save(any(ContentPartnerEntity.class));
    }

    @Test
    void update_omittedPartnerCodeKeepsTheExistingCode() {
        ApiResponse response = update(storedPartner(storedDataWithName("Partner")), createRequest("Partner"));

        assertEquals(HttpStatus.OK, response.getResponseCode());
        assertEquals("IGOT-OLD-ABCDE", captureSaved().getData().path(Constants.PARTNERCODE).asText());
    }

    @Test
    void update_nullStoredPartnerCodeFollowsLegacyFlow() {
        ObjectNode stored = storedDataWithName("Partner");
        stored.remove(Constants.PARTNERCODE);
        ObjectNode data = createRequest("Partner");
        data.put(Constants.PARTNERCODE, "IGOT-NEW-ABCDE");

        ApiResponse response = update(storedPartner(stored), data);

        assertEquals(HttpStatus.OK, response.getResponseCode());
        assertEquals("IGOT-NEW-ABCDE", captureSaved().getData().path(Constants.PARTNERCODE).asText());
    }

    @Test
    void update_blankStoredPartnerCodeFollowsLegacyFlow() {
        ObjectNode stored = storedDataWithName("Partner");
        stored.put(Constants.PARTNERCODE, "  ");
        ObjectNode data = createRequest("Partner");
        data.put(Constants.PARTNERCODE, "IGOT-NEW-ABCDE");

        ApiResponse response = update(storedPartner(stored), data);

        assertEquals(HttpStatus.OK, response.getResponseCode());
        assertEquals("IGOT-NEW-ABCDE", captureSaved().getData().path(Constants.PARTNERCODE).asText());
    }

    @Test
    void update_differentPartnerCodeIsRejectedEvenWhenEverythingElseIsValid() {
        ObjectNode stored = storedLtiData();
        stored.put(Constants.CONTENT_PARTNER_NAME, "Partner");
        stored.put(Constants.LICENCE_TYPE, Constants.LICENCE_TYPE_USER);
        ObjectNode data = createRequest("Partner");
        data.put(Constants.PROTOCOL, "LTI");
        data.set(Constants.LTI_CONFIGURATION, ltiConfig());
        data.put(Constants.LICENCE_TYPE, Constants.LICENCE_TYPE_USER);
        data.put(Constants.PARTNERCODE, "IGOT-OTHER-ZZZZZ");
        ContentPartnerEntity entity = storedPartner(stored);

        ApiResponse response = update(entity, data);

        assertEquals(HttpStatus.BAD_REQUEST, response.getResponseCode());
        assertEquals(Constants.CONTENT_PARTNER_CODE_CANNOT_BE_CHANGED, response.getParams().getErrMsg());
        verifyNothingChangedAfterRejectedUpdate(entity, "IGOT-OLD-ABCDE");
    }

    @Test
    void update_existingRulesKeepPrecedenceOverPartnerCodeCheck() {
        // duplicate name wins
        ObjectNode other = createRequest("Taken Name");
        other.put(Constants.PARTNERCODE, "IGOT-DIFF-AAAAA");
        when(entityRepository.findByContentPartnerName("Taken Name")).thenReturn(Optional.of(partnerOwnedBy("other-id")));
        assertEquals(Constants.CONTENT_PARTNER_NAME_ALREADY_PRESENT,
                update(storedPartner(storedDataWithName("Partner")), other).getParams().getErrMsg());

        // licence change wins
        ObjectNode stored = storedDataWithName("Partner");
        stored.put(Constants.LICENCE_TYPE, Constants.LICENCE_TYPE_USER);
        ObjectNode licence = createRequest("Partner");
        licence.put(Constants.LICENCE_TYPE, Constants.LICENCE_TYPE_COURSE);
        licence.put(Constants.PARTNERCODE, "IGOT-DIFF-AAAAA");
        assertEquals(Constants.LICENCE_TYPE_CANNOT_BE_CHANGED,
                update(storedPartner(stored), licence).getParams().getErrMsg());

        // missing LTI configuration wins
        ObjectNode lti = createRequest("Partner");
        lti.put(Constants.PROTOCOL, "LTI");
        lti.put(Constants.PARTNERCODE, "IGOT-DIFF-AAAAA");
        assertEquals(Constants.ERR_LTI_CONFIGURATION_REQUIRED,
                update(storedPartner(storedDataWithName("Partner")), lti).getParams().getErrMsg());
        verify(entityRepository, never()).save(any(ContentPartnerEntity.class));
    }

    @Test
    void update_partnerCodeCheckMakesNoExtraRepositoryQuery() {
        ObjectNode data = createRequest("Partner");
        data.put(Constants.PARTNERCODE, "IGOT-DIFF-AAAAA");

        update(storedPartner(storedDataWithName("Partner")), data);

        verify(entityRepository, never()).findByPartnerCode(anyString());
    }

    // ---------- partner code generation ----------

    @Test
    void create_partnerCodeHasTheExistingFormat() {
        ApiResponse response = service.createOrUpdate(createRequest("  acme   corp"));

        assertEquals(HttpStatus.OK, response.getResponseCode());
        String code = captureSaved().getData().path(Constants.PARTNERCODE).asText();
        assertEquals("IGOT-ACME-AAAAA", code);
        assertTrue(code.matches("^IGOT-[A-Z]+-[A-Z0-9]{5}$"));
    }

    @Test
    void create_partnerCodeUsesLettersOnlyOfTheFirstWord() {
        service.createOrUpdate(createRequest("e-Learning Hub"));

        assertEquals("IGOT-ELEARNING-AAAAA", captureSaved().getData().path(Constants.PARTNERCODE).asText());
    }

    @Test
    void create_existingPartnerCodeIsSkippedAndNextCandidateUsed() {
        when(secureRandom.nextInt(anyInt())).thenReturn(0, 0, 0, 0, 0, 1, 1, 1, 1, 1, 2, 2, 2, 2, 2);
        when(entityRepository.findByPartnerCode("IGOT-ACME-AAAAA")).thenReturn(Optional.of(new ContentPartnerEntity()));
        when(entityRepository.findByPartnerCode("IGOT-ACME-BBBBB")).thenReturn(Optional.of(new ContentPartnerEntity()));

        ApiResponse response = service.createOrUpdate(createRequest("Acme Corp"));

        assertEquals(HttpStatus.OK, response.getResponseCode());
        assertEquals("IGOT-ACME-CCCCC", captureSaved().getData().path(Constants.PARTNERCODE).asText());
        verify(entityRepository, times(3)).findByPartnerCode(anyString());
    }

    @Test
    void create_nameWithoutLettersInFirstWordFailsWithoutPersisting() {
        // The schema already rejects such names; this covers the defensive guard when validation is bypassed.
        ApiResponse response = service.createOrUpdate(createRequest("123 Academy"));

        assertEquals(HttpStatus.INTERNAL_SERVER_ERROR, response.getResponseCode());
        assertEquals("Unable to derive a partner code prefix from the partner name", response.getParams().getErrMsg());
        verify(entityRepository, never()).save(any(ContentPartnerEntity.class));
        verifyNoInteractions(esUtilService, cacheService);
    }

    @Test
    void create_emptyCharacterConfigurationFailsWithoutPersisting() {
        for (String configured : new String[]{null, "", "   "}) {
            when(cbServerProperties.getPartnerCodeChar()).thenReturn(configured);

            ApiResponse response = service.createOrUpdate(createRequest("Acme Corp"));

            assertEquals(HttpStatus.INTERNAL_SERVER_ERROR, response.getResponseCode());
            assertEquals(Constants.FAILED, response.getParams().getStatus());
            assertEquals("Partner code generation is not configured", response.getParams().getErrMsg());
        }
        verify(entityRepository, never()).findByPartnerCode(anyString());
        verify(entityRepository, never()).save(any(ContentPartnerEntity.class));
        verifyNoInteractions(esUtilService, cacheService);
    }

    @Test
    void create_partnerCodeLengthIsConfigurable() {
        when(cbServerProperties.getPartnerCodeLength()).thenReturn(8);

        service.createOrUpdate(createRequest("Acme Corp"));

        assertEquals("IGOT-ACME-AAAAAAAA", captureSaved().getData().path(Constants.PARTNERCODE).asText());
    }

    @Test
    void create_maxAttemptsIsConfigurable() {
        when(cbServerProperties.getPartnerCodeMaxAttempts()).thenReturn(3);
        when(entityRepository.findByPartnerCode(anyString())).thenReturn(Optional.of(new ContentPartnerEntity()));

        ApiResponse response = service.createOrUpdate(createRequest("Acme Corp"));

        assertEquals(HttpStatus.INTERNAL_SERVER_ERROR, response.getResponseCode());
        assertEquals("Unable to generate a unique partner code", response.getParams().getErrMsg());
        verify(entityRepository, times(3)).findByPartnerCode(anyString());
    }

    @Test
    void create_nonPositiveAttemptsOrLengthFailsAsNotConfigured() {
        when(cbServerProperties.getPartnerCodeMaxAttempts()).thenReturn(0);
        assertEquals("Partner code generation is not configured",
                service.createOrUpdate(createRequest("Acme Corp")).getParams().getErrMsg());

        when(cbServerProperties.getPartnerCodeMaxAttempts()).thenReturn(20);
        when(cbServerProperties.getPartnerCodeLength()).thenReturn(0);
        assertEquals("Partner code generation is not configured",
                service.createOrUpdate(createRequest("Acme Corp")).getParams().getErrMsg());

        verify(entityRepository, never()).findByPartnerCode(anyString());
        verify(entityRepository, never()).save(any(ContentPartnerEntity.class));
    }

    @Test
    void create_partnerCodeAttemptsAreBoundedAndNothingIsPersistedOrIndexed() {
        when(entityRepository.findByPartnerCode(anyString())).thenReturn(Optional.of(new ContentPartnerEntity()));

        ApiResponse response = service.createOrUpdate(createRequest("Acme Corp"));

        assertEquals(HttpStatus.INTERNAL_SERVER_ERROR, response.getResponseCode());
        assertEquals(Constants.FAILED, response.getParams().getStatus());
        assertEquals("Unable to generate a unique partner code", response.getParams().getErrMsg());
        verify(entityRepository, times(20)).findByPartnerCode(anyString());
        verify(entityRepository, never()).save(any(ContentPartnerEntity.class));
        verifyNoInteractions(esUtilService, cacheService);
    }

    // ---------- provider preference ----------

    @Test
    void update_rebalancesWithStoredAndRequestedDataBeforeSaving() {
        ObjectNode stored = storedLegacyData();
        ObjectNode data = createRequest("Partner");
        data.put(Constants.PROVIDER_PREFERENCE, true);

        ApiResponse response = update(storedPartner(stored), data);

        assertEquals(HttpStatus.OK, response.getResponseCode());
        verify(userGroupLicenceRebalancer).rebalanceIfNeeded("id-123", stored, data);
        verify(licenceAlertThresholdSync).syncIfLimitChanged("id-123", stored, data);
        assertTrue(captureSaved().getData().path(Constants.PROVIDER_PREFERENCE).asBoolean());
    }

    @Test
    void update_rebalanceFails_notSaved() {
        when(userGroupLicenceRebalancer.rebalanceIfNeeded(anyString(), any(), any())).thenReturn(false);
        ObjectNode data = createRequest("Partner");
        data.put(Constants.PROVIDER_PREFERENCE, true);

        ApiResponse response = update(storedPartner(storedLegacyData()), data);

        assertEquals(HttpStatus.INTERNAL_SERVER_ERROR, response.getResponseCode());
        assertEquals(Constants.USER_GROUP_LICENCE_REBALANCE_FAILED, response.getParams().getErrMsg());
        verify(entityRepository, never()).save(any(ContentPartnerEntity.class));
        verifyNoInteractions(licenceAlertThresholdSync);
    }

    @Test
    void create_doesNotSetProviderPreference() {
        ApiResponse response = service.createOrUpdate(createRequest("Partner"));

        assertEquals(HttpStatus.OK, response.getResponseCode());
        assertFalse(captureSaved().getData().has(Constants.PROVIDER_PREFERENCE));
        verifyNoInteractions(userGroupLicenceRebalancer);
    }
}
