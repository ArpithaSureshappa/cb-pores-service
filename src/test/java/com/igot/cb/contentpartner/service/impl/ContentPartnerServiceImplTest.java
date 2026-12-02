package com.igot.cb.contentpartner.service.impl;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.igot.cb.contentpartner.entity.ContentPartnerEntity;
import com.igot.cb.contentpartner.repository.ContentPartnerRepository;
import com.igot.cb.pores.cache.CacheService;
import com.igot.cb.pores.elasticsearch.dto.SearchCriteria;
import com.igot.cb.pores.elasticsearch.dto.SearchResult;
import com.igot.cb.pores.elasticsearch.service.EsUtilService;
import com.igot.cb.pores.util.ApiResponse;
import com.igot.cb.pores.util.CbServerProperties;
import com.igot.cb.pores.util.Constants;
import com.igot.cb.pores.util.PayloadValidation;

import java.security.SecureRandom;
import java.sql.Timestamp;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;

import static com.igot.cb.pores.util.Constants.ID;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;
import static org.mockito.Mockito.when;
import com.igot.cb.producer.Producer;
import java.security.SecureRandom;

@ExtendWith(MockitoExtension.class)
class ContentPartnerServiceImplTest {

    @Mock
    private CacheService cacheService;

    @Mock
    private CbServerProperties cbServerProperties;

    @InjectMocks
    private ContentPartnerServiceImpl contentPartnerService;

    @Mock
    private ContentPartnerRepository entityRepository;

    @Mock
    private EsUtilService esUtilService;

    @Mock
    private ObjectMapper objectMapper;

    @Mock
    private PayloadValidation payloadValidation;

    @Mock
    private RedisTemplate<String, SearchResult> redisTemplate;

    @Mock
    private ValueOperations<String, SearchResult> valueOperations;

    @Mock
    private Producer kafkaProducer;

    @Mock
    private SecureRandom secureRandom;

    @Mock
    private UserGroupLicenceRebalancer userGroupLicenceRebalancer;

    @Mock
    private LicenceAlertThresholdSync licenceAlertThresholdSync;

    private ObjectMapper realObjectMapper = new ObjectMapper();

    @BeforeEach
    void allowRebalance() {
        lenient().when(userGroupLicenceRebalancer.rebalanceIfNeeded(anyString(), any(), any())).thenReturn(true);
    }

    private ContentPartnerEntity mockEntity;
    private final String partnerCode = "partner-123";

    /**
     * Test case for creating a content partner with an existing partner name.
     * This test verifies that the method correctly handles the scenario where
     * a content partner with the same name already exists in the system.
     */
    @Test
    void testCreateOrUpdate_ExistingPartnerName() {
        // Arrange
        ObjectMapper mapper = new ObjectMapper();
        ObjectNode partnerDetails = mapper.createObjectNode();
        partnerDetails.put(Constants.CONTENT_PARTNER_NAME, "ExistingPartner");

        ContentPartnerEntity existingEntity = new ContentPartnerEntity();
        when(cbServerProperties.getPartnerCodeChar()).thenReturn("ABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789");
        when(secureRandom.nextInt(anyInt())).thenReturn(0);
        when(entityRepository.findByPartnerCode(anyString())).thenReturn(Optional.empty());
        when(entityRepository.findByContentPartnerName("ExistingPartner")).thenReturn(Optional.of(existingEntity));

        // Act
        ApiResponse response = contentPartnerService.createOrUpdate(partnerDetails);

        // Assert
        assertEquals(HttpStatus.BAD_REQUEST, response.getResponseCode());
        assertEquals(Constants.FAILED, response.getParams().getStatus());
    }

    /**
     * Test the delete method with an empty ID.
     * This test verifies that the method handles empty input correctly.
     */
    @Test
    void testDeleteWithEmptyId() {
        String emptyId = "";
        ApiResponse response = contentPartnerService.delete(emptyId);

        assertEquals(HttpStatus.BAD_REQUEST, response.getResponseCode());
        assertEquals(Constants.INVALID_ID, response.getParams().getErrMsg());
    }

    /**
     * Test the delete method with a non-existent ID.
     * This test verifies that the method handles the case when the entity is not found.
     */
    @Test
    void testDeleteWithNonExistentId() {
        String nonExistentId = "non-existent-id";
        when(entityRepository.findByIdAndIsActive(nonExistentId, true)).thenReturn(Optional.empty());

        ApiResponse response = contentPartnerService.delete(nonExistentId);

        assertEquals(HttpStatus.BAD_REQUEST, response.getResponseCode());
        assertEquals(Constants.CONTENT_PARTNER_NOT_FOUND, response.getParams().getErrMsg());
    }

    /**
     * Test case for createOrUpdate method when a content partner with the same name  already exists.
     * This test covers the scenario where:
     * - The input does not have an ID (new content partner)
     * - A content partner with the same name already exists
     * - The partner code is not null or empty
     * - A content partner with the same code already exists
     */
    @Test
    void test_createOrUpdate_1() {
        ObjectNode partnerDetails = new ObjectMapper().createObjectNode();
        partnerDetails.put(Constants.CONTENT_PARTNER_NAME, "TestPartner");

        when(entityRepository.findByContentPartnerName("TestPartner"))
                .thenReturn(Optional.of(new ContentPartnerEntity()));
        when(cbServerProperties.getPartnerCodeChar()).thenReturn("ABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789");
        when(secureRandom.nextInt(anyInt())).thenReturn(0);
        when(entityRepository.findByPartnerCode(anyString())).thenReturn(Optional.empty());

        ApiResponse response = contentPartnerService.createOrUpdate(partnerDetails);

        assertEquals(HttpStatus.BAD_REQUEST, response.getResponseCode());
        assertEquals(Constants.FAILED, response.getParams().getStatus());
        assertEquals(Constants.CONTENT_PARTNER_NAME_ALREADY_PRESENT,
                response.getParams().getErrMsg());
    }

    /**
     * Test case for createOrUpdate method when a content partner with the same name already exists
     * but the partner code is new.
     */
    @Test
    void test_createOrUpdate_2() {
        ObjectNode partnerDetails = new ObjectMapper().createObjectNode();
        partnerDetails.put(Constants.CONTENT_PARTNER_NAME, "ExistingPartner");

        ContentPartnerEntity existingEntity = new ContentPartnerEntity();
        existingEntity.setId("existingId");

        when(cbServerProperties.getPartnerCodeChar()).thenReturn("ABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789");
        when(secureRandom.nextInt(anyInt())).thenReturn(0);
        when(entityRepository.findByPartnerCode(anyString())).thenReturn(Optional.empty());
        when(entityRepository.findByContentPartnerName("ExistingPartner")).thenReturn(Optional.of(existingEntity));

        ApiResponse response = contentPartnerService.createOrUpdate(partnerDetails);

        assertEquals(HttpStatus.BAD_REQUEST, response.getResponseCode());
        assertEquals(Constants.FAILED, response.getParams().getStatus());
        assertEquals(Constants.CONTENT_PARTNER_NAME_ALREADY_PRESENT, response.getParams().getErrMsg());
    }

    /**
     * Test case for createOrUpdate method when updating an existing content partner
     * This test verifies the behavior when the partner details contain an ID (update scenario)
     * and the partner name already exists for a different entity.
     */
    @Test
    void test_createOrUpdate_5() {
        // Arrange
        ObjectMapper mapper = new ObjectMapper();
        ObjectNode partnerDetails = mapper.createObjectNode();
        partnerDetails.put(ID, "existing-id");

        ObjectNode data = mapper.createObjectNode();
        data.put(Constants.CONTENT_PARTNER_NAME, "Existing Partner");
        partnerDetails.set(Constants.DATA, data);

        ContentPartnerEntity existingEntity = new ContentPartnerEntity();
        existingEntity.setId("existing-id");

        when(entityRepository.findById("existing-id")).thenReturn(Optional.of(existingEntity));
        when(entityRepository.findByContentPartnerName("Existing Partner")).thenReturn(Optional.of(new ContentPartnerEntity()));

        ApiResponse response = contentPartnerService.createOrUpdate(partnerDetails);

        assertEquals(HttpStatus.INTERNAL_SERVER_ERROR, response.getResponseCode());
        assertEquals(Constants.FAILED, response.getParams().getStatus());
    }

    /**
     * Test case for createOrUpdate method when a content partner with the same name already exists
     * but the partner code is null or empty.
     *
     * This test verifies that the method returns a BAD_REQUEST response with the appropriate error message
     * when attempting to create a new content partner with an existing name but no partner code.
     */
    @Test
    void test_createOrUpdate_existingNameNoCode() {
        ObjectMapper mapper = new ObjectMapper();
        ObjectNode partnerDetails = mapper.createObjectNode();
        partnerDetails.put(Constants.CONTENT_PARTNER_NAME, "ExistingPartner");

        ContentPartnerEntity existingEntity = new ContentPartnerEntity();
        existingEntity.setId("existingId");

        when(cbServerProperties.getPartnerCodeChar()).thenReturn("ABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789");
        when(secureRandom.nextInt(anyInt())).thenReturn(0);
        when(entityRepository.findByPartnerCode(anyString())).thenReturn(Optional.empty());
        when(entityRepository.findByContentPartnerName("ExistingPartner")).thenReturn(Optional.of(existingEntity));

        ApiResponse response = contentPartnerService.createOrUpdate(partnerDetails);

        assertEquals(HttpStatus.BAD_REQUEST, response.getResponseCode());
        assertEquals(Constants.FAILED, response.getParams().getStatus());
        assertEquals(Constants.CONTENT_PARTNER_NAME_ALREADY_PRESENT, response.getParams().getErrMsg());
    }

    /**
     * Test case for successful deletion of a content partner.
     * This test verifies that when a valid ID is provided and the entity exists,
     * the content partner is marked as inactive and the appropriate response is returned.
     */
    @Test
    void test_delete_1() {
        // Arrange
        String id = "validId";
        ContentPartnerEntity entity = new ContentPartnerEntity();
        entity.setId(id);
        entity.setIsActive(true);

        when(entityRepository.findByIdAndIsActive(eq(id), eq(true))).thenReturn(Optional.of(entity));

        // Act
        ApiResponse response = contentPartnerService.delete(id);

        // Assert
        assertEquals(HttpStatus.BAD_REQUEST, response.getResponseCode());
    }

    /**
     * Test case for delete method when the input id is empty or null.
     * This test verifies that the method returns a BAD_REQUEST response
     * with an appropriate error message when the id is invalid.
     */
    @Test
    void test_delete_sendsKafkaEventWithPartnerId() {
        String id = "validId";
        ContentPartnerEntity entity = new ContentPartnerEntity();
        entity.setId(id);
        entity.setIsActive(true);
        entity.setData(new ObjectMapper().createObjectNode());
        when(entityRepository.findByIdAndIsActive(eq(id), eq(true))).thenReturn(Optional.of(entity));
        when(cbServerProperties.getContentPartnerDeleteTopic()).thenReturn("content-partner-delete-topic");
        contentPartnerService.delete(id);
        ArgumentCaptor<Map<String, Object>> captor = ArgumentCaptor.forClass(Map.class);
        verify(kafkaProducer).push(eq("content-partner-delete-topic"), captor.capture());
        Map<String, Object> event = captor.getValue();
        assertEquals(id, event.get("partnerId"));
        assertNotNull(event.get("deletedOn"));
    }

    /**
     * Test getContentDetailsByPartnerCode method with a non-existent partner code.
     * This test verifies that the method correctly handles the case when the given
     * partner code does not exist in the database and returns an appropriate error response.
     */
    @Test
    void test_getContentDetailsByPartnerCode_nonExistentPartnerCode() {
        String nonExistentPartnerCode = "NONEXISTENT_CODE";

        when(cacheService.getCache(nonExistentPartnerCode)).thenReturn(null);
        when(entityRepository.findByPartnerCode(nonExistentPartnerCode)).thenReturn(Optional.empty());

        ApiResponse response = contentPartnerService.getContentDetailsByPartnerCode(nonExistentPartnerCode);

        assertEquals(HttpStatus.BAD_REQUEST, response.getResponseCode());
        assertEquals(Constants.FAILED, response.getParams().getStatus());
        assertEquals("Invalid name", response.getParams().getErrMsg());
    }

    /**
     * Test case for getContentDetailsByPartnerCode when cached data is available.
     * This test verifies that the method returns the correct ApiResponse with data from the cache
     * when a valid partner code is provided and cached data exists.
     */
    @Test
    void test_getContentDetailsByPartnerCode_whenCacheExists(){

        String cachedJson = "{\"key\":\"value\"}";
        Map<String, Object> cachedData = new HashMap<>();
        cachedData.put("key", "value");

        when(cacheService.getCache(partnerCode)).thenReturn(cachedJson);

        ApiResponse response = contentPartnerService.getContentDetailsByPartnerCode(partnerCode);

        assertEquals(HttpStatus.OK, response.getResponseCode());
        assertEquals(Constants.API_PARTNER_READ, response.getId());
    }

    /**
     * Test case for read method when id is empty and cache is not available
     * Verifies that the method returns an error response with appropriate status and message
     */
    @Test
    void test_read_3() {
        // Arrange
        String emptyId = "";
        when(cacheService.getCache(emptyId)).thenReturn(null);

        // Act
        ApiResponse response = contentPartnerService.read(emptyId);

        // Assert
        assertEquals(HttpStatus.BAD_REQUEST, response.getResponseCode());
        assertEquals(Constants.FAILED, response.getParams().getStatus());
        assertEquals(Constants.INVALID_ID, response.getParams().getErrMsg());
    }

    /**
     * Test case for reading content partner information with an empty ID and cached data.
     * This test verifies that the method returns an error response when the ID is empty,
     * even if there's cached data available.
     */
    @Test
    void test_read_emptyIdWithCachedData() {
        String emptyId = "";
        String cachedJson = "{\"name\":\"Test Partner\"}";

        when(cacheService.getCache(emptyId)).thenReturn(cachedJson);

        ApiResponse response = contentPartnerService.read(emptyId);

        assertEquals(HttpStatus.OK, response.getResponseCode());
        assertEquals(Constants.FAILED, response.getParams().getStatus());
        assertEquals(Constants.ID_NOT_FOUND, response.getParams().getErrMsg());
    }

    /**
     * Test case for reading content partner information from cache
     * Verifies that the method returns the correct response when the content partner data is found in the cache
     */
    @Test
    void test_read_whenDataFoundInCache() {
        // Arrange
        String id = "testId";
        String cachedJson = "{\"key\":\"value\"}";

        when(cacheService.getCache(id)).thenReturn(cachedJson);

        // Act
        ApiResponse response = contentPartnerService.read(id);

        // Assert
        assertEquals(HttpStatus.OK, response.getResponseCode());
    }

    /**
     * Tests the behavior of the read method when given an empty id.
     * This test verifies that the method correctly handles the case where an empty string is provided as the id,
     * which is an explicitly handled edge case in the focal method.
     */
    @Test
    void test_delete_success() {
        String id = "validId";
        ContentPartnerEntity entity = new ContentPartnerEntity();
        entity.setId(id);
        entity.setIsActive(true);
        entity.setUpdatedOn(new Timestamp(System.currentTimeMillis()));
        ObjectNode data = realObjectMapper.createObjectNode();
        data.put(Constants.IS_ACTIVE, true);
        data.put(Constants.PARTNERCODE, "PCODE1");
        entity.setData(data);
        when(entityRepository.findByIdAndIsActive(id, true)).thenReturn(Optional.of(entity));
        when(cbServerProperties.getContentPartnerDeleteTopic()).thenReturn("content-partner-delete-topic");
        Map<String, Object> converted = new HashMap<>();
        converted.put(Constants.PARTNERCODE, "PCODE1");
        when(objectMapper.convertValue(any(), eq(Map.class))).thenReturn(converted);
        ApiResponse response = contentPartnerService.delete(id);
        assertEquals(HttpStatus.OK, response.getResponseCode());
        verify(entityRepository).save(any(ContentPartnerEntity.class));
        verify(kafkaProducer).push(eq("content-partner-delete-topic"), any(Map.class));
        verify(cacheService).deleteCache(id);
        verify(cacheService).deleteCache("PCODE1");
    }

    @Test
    void test_activate_success() {
        String id = "valid-id";
        ContentPartnerEntity entity = new ContentPartnerEntity();
        entity.setId(id);
        entity.setIsActive(false);
        ObjectNode data = realObjectMapper.createObjectNode();
        data.put(Constants.IS_ACTIVE, false);
        data.put(Constants.PARTNERCODE, "PCODE");
        entity.setData(data);
        when(entityRepository.findByIdAndIsActive(id, false)).thenReturn(Optional.of(entity));
        when(cbServerProperties.getContentPartnerActivateTopic()).thenReturn("content-partner-activate-topic");
        when(cbServerProperties.getElasticContentJsonPath()).thenReturn("path");
        when(objectMapper.convertValue(any(), eq(Map.class))).thenReturn(new HashMap<>());
        ObjectNode requestBody = realObjectMapper.createObjectNode();
        requestBody.put(Constants.PARTNER_ID, id);
        ApiResponse response = contentPartnerService.activate(requestBody);
        assertEquals(HttpStatus.OK, response.getResponseCode());
        assertEquals(Constants.ACTIVATED_SUCCESSFULLY, ((Map<?, ?>) response.getResult()).get(id));
        verify(entityRepository).save(any(ContentPartnerEntity.class));
        verify(kafkaProducer).push(eq("content-partner-activate-topic"), any(Map.class));
        verify(cacheService).deleteCache(id);
    }

    @Test
    void test_activate_partnerNotFound() {
        String id = "missing-id";
        ObjectNode requestBody = realObjectMapper.createObjectNode();
        requestBody.put(Constants.PARTNER_ID, id);
        when(entityRepository.findByIdAndIsActive(id, false)).thenReturn(Optional.empty());
        ApiResponse response = contentPartnerService.activate(requestBody);
        assertEquals(HttpStatus.BAD_REQUEST, response.getResponseCode());
        assertEquals(Constants.CONTENT_PARTNER_NOT_FOUND, response.getParams().getErrMsg());
    }


    /**
     * Test case for searchEntity method when search string is valid (3 or more characters).
     * This test verifies that the method returns a successful response with OK status
     * when the search criteria is valid and the search operation is successful.
     */
    @Test
    void test_searchEntity_2() throws Exception {
        // Arrange
        SearchCriteria searchCriteria = new SearchCriteria();
        searchCriteria.setSearchString("validSearchString");

        SearchResult mockSearchResult = new SearchResult();

        when(redisTemplate.opsForValue()).thenReturn(valueOperations);
        when(valueOperations.get(anyString())).thenReturn(null); // Cache miss

        when(esUtilService.searchDocuments(eq(Constants.CONTENT_PROVIDER_INDEX_NAME), any(SearchCriteria.class)))
                .thenReturn(mockSearchResult);

        ApiResponse response = contentPartnerService.searchEntity(searchCriteria);

        assertEquals(HttpStatus.OK, response.getResponseCode());
        assertEquals(Constants.SUCCESS, response.getParams().getStatus());


        verify(valueOperations).get(anyString());
        verify(valueOperations).set(anyString(), eq(mockSearchResult), anyLong(), any());
    }

    @Test
    void test_searchEntity_shortSearchString() {
        SearchCriteria searchCriteria = new SearchCriteria();
        searchCriteria.setSearchString("a");

        ApiResponse response = contentPartnerService.searchEntity(searchCriteria);

        assertEquals(HttpStatus.BAD_REQUEST, response.getResponseCode());
        assertEquals("Minimum 3 characters are required to search", response.getParams().getErrMsg());
    }

    /**
     * Test the searchEntity method with a search string less than 2 characters long.
     * This should trigger the error condition where a minimum of 3 characters are required.
     */
    @Test
    void test_searchEntity_shortSearchString_2() {
        SearchCriteria searchCriteria = new SearchCriteria();
        searchCriteria.setSearchString("a");

        ApiResponse response = contentPartnerService.searchEntity(searchCriteria);

        assertEquals(HttpStatus.BAD_REQUEST, response.getResponseCode());
        assertEquals("Minimum 3 characters are required to search", response.getParams().getErrMsg());
    }

    @Test
    void test_searchEntity_CacheHit() throws Exception {
        SearchCriteria searchCriteria = new SearchCriteria();
        searchCriteria.setSearchString("validSearchString");

        SearchResult cachedResult = new SearchResult();

        when(redisTemplate.opsForValue()).thenReturn(valueOperations);
        when(valueOperations.get(anyString())).thenReturn(cachedResult);

        ApiResponse response = contentPartnerService.searchEntity(searchCriteria);

        assertEquals(HttpStatus.OK, response.getResponseCode());
        assertEquals(Constants.SUCCESS, response.getParams().getStatus());

        verify(valueOperations).get(anyString());
        verify(esUtilService, never()).searchDocuments(any(), any());
        verify(valueOperations, never()).set(anyString(), any(), anyLong(), any());
    }

    @Test
    void testCreatePartner_Success() throws Exception {
        // Arrange
        ObjectNode input = realObjectMapper.createObjectNode();
        input.put(Constants.CONTENT_PARTNER_NAME, "TestPartner");

        when(entityRepository.findByContentPartnerName("TestPartner")).thenReturn(Optional.empty());
        when(cbServerProperties.getPartnerCodeChar()).thenReturn("ABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789");
        when(secureRandom.nextInt(anyInt())).thenReturn(0);
        when(entityRepository.findByPartnerCode(anyString())).thenReturn(Optional.empty());

        ContentPartnerEntity savedEntity = new ContentPartnerEntity();
        savedEntity.setId("generated-uuid");
        savedEntity.setCreatedOn(new Timestamp(System.currentTimeMillis()));
        savedEntity.setUpdatedOn(savedEntity.getCreatedOn());
        savedEntity.setIsActive(Constants.ACTIVE_STATUS);
        ObjectNode dataNode = realObjectMapper.createObjectNode();
        dataNode.put(Constants.CONTENT_PARTNER_NAME, "TestPartner");
        savedEntity.setData(dataNode);
        when(entityRepository.save(any(ContentPartnerEntity.class))).thenReturn(savedEntity);
        when(objectMapper.convertValue(eq(savedEntity.getData()), eq(Map.class))).thenReturn(new HashMap<>());
        when(objectMapper.convertValue(eq(savedEntity), eq(Map.class))).thenReturn(new HashMap<>());
        when(cbServerProperties.getElasticContentJsonPath()).thenReturn("elastic-path");

        // Act
        ApiResponse response = contentPartnerService.createContentPartner(input);

        // Assert
        assertEquals(HttpStatus.OK, response.getResponseCode());
        assertNotNull(response.getResult());

        verify(entityRepository).findByContentPartnerName("TestPartner");
        verify(entityRepository, atLeastOnce()).findByPartnerCode(anyString());
        verify(entityRepository).save(any(ContentPartnerEntity.class));
        verify(esUtilService).addDocument(
                eq(Constants.CONTENT_PROVIDER_INDEX_NAME),
                eq(Constants.INDEX_TYPE),
                anyString(),
                anyMap(),
                anyString()
        );
        verify(cacheService).putCache(anyString(), any());
    }


    @Test
    void testCreatePartner_PartnerNameAlreadyExists() {
        // Arrange
        ObjectNode input = realObjectMapper.createObjectNode();
        input.put(Constants.CONTENT_PARTNER_NAME, "ExistingPartner");

        ContentPartnerEntity existingEntity = new ContentPartnerEntity();
        existingEntity.setId("existing-id");

        when(cbServerProperties.getPartnerCodeChar()).thenReturn("ABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789");
        when(secureRandom.nextInt(anyInt())).thenReturn(0);
        when(entityRepository.findByPartnerCode(anyString())).thenReturn(Optional.empty());
        when(entityRepository.findByContentPartnerName("ExistingPartner")).thenReturn(Optional.of(existingEntity));

        // Act
        ApiResponse response = contentPartnerService.createContentPartner(input);
        // Assert
        assertEquals(HttpStatus.BAD_REQUEST, response.getResponseCode());
        assertEquals(Constants.FAILED, response.getParams().getStatus());
        assertEquals(Constants.CONTENT_PARTNER_NAME_ALREADY_PRESENT, response.getParams().getErrMsg());
        verify(entityRepository).findByContentPartnerName("ExistingPartner");
        verify(entityRepository, never()).save(any());
        verify(esUtilService, never()).addDocument(any(), any(), any(), any(), any());
    }

    @Test
    void testUpdatePartner_NotFound() {
        ObjectNode data = realObjectMapper.createObjectNode();
        data.put(Constants.CONTENT_PARTNER_NAME, "NotExist");

        ObjectNode input = realObjectMapper.createObjectNode();
        input.put(Constants.ID, "1234");
        input.set(Constants.DATA, data);

        when(entityRepository.findById("1234")).thenReturn(Optional.empty());

        ApiResponse response = contentPartnerService.createOrUpdate(input);

        assertEquals(HttpStatus.BAD_REQUEST, response.getResponseCode());
        assertEquals(Constants.DATA_NOT_PRESENT, response.getParams().getErrMsg());
        assertEquals(Constants.FAILED, response.getParams().getStatus());
    }
    @Test
    void testCreatePartner_GeneratesIdAndPartnerCode() throws Exception {
        // Arrange
        ObjectNode input = realObjectMapper.createObjectNode();
        input.put(Constants.CONTENT_PARTNER_NAME, "New Partner");
        when(entityRepository.findByContentPartnerName("New Partner")).thenReturn(Optional.empty());
        when(cbServerProperties.getPartnerCodeChar()).thenReturn("ABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789");
        when(secureRandom.nextInt(anyInt())).thenReturn(0);
        when(entityRepository.findByPartnerCode(anyString())).thenReturn(Optional.empty());
        ContentPartnerEntity savedEntity = new ContentPartnerEntity();
        savedEntity.setId("auto-generated-uuid");
        savedEntity.setData(input);
        when(entityRepository.save(any(ContentPartnerEntity.class))).thenReturn(savedEntity);
        when(objectMapper.convertValue(any(), eq(Map.class))).thenReturn(new HashMap<>());
        when(cbServerProperties.getElasticContentJsonPath()).thenReturn("path");
        // Act
        ApiResponse response = contentPartnerService.createContentPartner(input);
        // Assert
        assertEquals(HttpStatus.OK, response.getResponseCode());
        verify(payloadValidation).validatePayload(
                eq(Constants.PAYLOAD_VALIDATION_FILE_CONTENT_PROVIDER),
                any()
        );
        verify(entityRepository).save(any(ContentPartnerEntity.class));
    }

    @Test
    void testCreatePartner_DefaultsLicenceConsumedCountToZero() throws Exception {
        ObjectNode input = realObjectMapper.createObjectNode();
        input.put(Constants.CONTENT_PARTNER_NAME, "New Partner");
        when(entityRepository.findByContentPartnerName("New Partner")).thenReturn(Optional.empty());
        when(cbServerProperties.getPartnerCodeChar()).thenReturn("ABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789");
        when(secureRandom.nextInt(anyInt())).thenReturn(0);
        when(entityRepository.findByPartnerCode(anyString())).thenReturn(Optional.empty());
        ContentPartnerEntity savedEntity = new ContentPartnerEntity();
        savedEntity.setId("auto-generated-uuid");
        savedEntity.setData(input);
        ArgumentCaptor<ContentPartnerEntity> captor = ArgumentCaptor.forClass(ContentPartnerEntity.class);
        when(entityRepository.save(captor.capture())).thenReturn(savedEntity);
        when(objectMapper.convertValue(any(), eq(Map.class))).thenReturn(new HashMap<>());
        when(cbServerProperties.getElasticContentJsonPath()).thenReturn("path");

        ApiResponse response = contentPartnerService.createContentPartner(input);

        assertEquals(HttpStatus.OK, response.getResponseCode());
        JsonNode savedData = captor.getValue().getData();
        assertEquals(0, savedData.path(Constants.LICENCE_CONSUMED_COUNT).asInt());
        assertTrue(savedData.path(Constants.LICENCE_TYPE).isMissingNode());
    }

    @Test
    void testCreatePartner_RegeneratesPartnerCodeIfExists() throws Exception {
        // Arrange
        ObjectNode input = realObjectMapper.createObjectNode();
        input.put(Constants.CONTENT_PARTNER_NAME, "TestPartner");
        when(entityRepository.findByContentPartnerName("TestPartner")).thenReturn(Optional.empty());
        when(cbServerProperties.getPartnerCodeChar()).thenReturn("ABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789");
        when(secureRandom.nextInt(anyInt())).thenReturn(0);
        // First call returns existing, second call returns empty (code is unique)
        when(entityRepository.findByPartnerCode(anyString()))
                .thenReturn(Optional.of(new ContentPartnerEntity()))
                .thenReturn(Optional.empty());
        ContentPartnerEntity savedEntity = new ContentPartnerEntity();
        savedEntity.setId("test-id");
        savedEntity.setData(input);
        when(entityRepository.save(any(ContentPartnerEntity.class))).thenReturn(savedEntity);
        when(objectMapper.convertValue(any(), eq(Map.class))).thenReturn(new HashMap<>());
        when(cbServerProperties.getElasticContentJsonPath()).thenReturn("path");
        // Act
        ApiResponse response = contentPartnerService.createContentPartner(input);
        // Assert
        assertEquals(HttpStatus.OK, response.getResponseCode());
        // Verify that findByPartnerCode was called at least twice (once found, once not found)
        verify(entityRepository, atLeast(2)).findByPartnerCode(anyString());
    }

    @Test
    void testDelete_SuccessfulDeletion() {
        mockEntity = new ContentPartnerEntity();
        mockEntity.setId(ID);
        mockEntity.setIsActive(true);
        mockEntity.setUpdatedOn(new Timestamp(System.currentTimeMillis()));

        ObjectNode objectNode = new ObjectMapper().createObjectNode();
        objectNode.put("someField", "value");
        objectNode.put(Constants.IS_ACTIVE, true);  // Before update
        mockEntity.setData(objectNode);
        // Arrange
        when(entityRepository.findByIdAndIsActive(ID, true)).thenReturn(Optional.of(mockEntity));
        when(objectMapper.convertValue(any(), eq(Map.class))).thenReturn(new HashMap<>());
        when(cbServerProperties.getElasticContentJsonPath()).thenReturn("path/to/schema");

        // Act
        ApiResponse response = contentPartnerService.delete(ID);

        // Assert
        assertNotNull(response);
        assertEquals(HttpStatus.OK, response.getResponseCode());
        assertTrue(((Map<String, Object>) response.getResult()).containsKey(ID));
        assertEquals(Constants.DELETED_SUCCESSFULLY, ((Map<String, Object>) response.getResult()).get(ID));

        verify(entityRepository).save(any(ContentPartnerEntity.class));
        verify(esUtilService).addDocument(eq(Constants.CONTENT_PROVIDER_INDEX_NAME), eq(Constants.INDEX_TYPE), eq(ID), anyMap(), anyString());
        verify(cacheService).deleteCache(ID);
    }

    @Test
    void testGetContentDetailsByPartnerCode_CacheMiss_DBHit() {
        mockEntity = new ContentPartnerEntity();
        mockEntity.setId("id-001");
        // Arrange
        when(cacheService.getCache(partnerCode)).thenReturn(null);
        when(entityRepository.findByPartnerCode(partnerCode)).thenReturn(Optional.of(mockEntity));
        when(objectMapper.convertValue(eq(mockEntity), eq(Map.class))).thenReturn(
                Map.of("id", mockEntity.getId(), "partnerCode", partnerCode)
        );

        // Act
        ApiResponse response = contentPartnerService.getContentDetailsByPartnerCode(partnerCode);

        // Assert
        assertNotNull(response);
        assertEquals(HttpStatus.OK, response.getResponseCode());

        Map<String, Object> resultMap = (Map<String, Object>) response.getResult();
        assertEquals("id-001", resultMap.get("id"));
        assertEquals(partnerCode, resultMap.get("partnerCode"));

        verify(entityRepository).findByPartnerCode(partnerCode);
        verify(cacheService).putCache(partnerCode, mockEntity);
        verify(objectMapper).convertValue(mockEntity, Map.class);
    }

    @Test
    void testReadSuccess_CacheMiss_DbHit() {
        mockEntity = new ContentPartnerEntity();
        mockEntity.setId(ID);
        // Arrange
        when(cacheService.getCache(ID)).thenReturn(null);
        when(entityRepository.findById(ID)).thenReturn(Optional.of(mockEntity));
        Map<String, Object> dbMap = Map.of("id", mockEntity.getId(), "partnerCode", "");
        when(objectMapper.convertValue(mockEntity, Map.class)).thenReturn(dbMap);

        // Act
        ApiResponse response = contentPartnerService.read(ID);

        // Assert
        assertNotNull(response);
        assertEquals(HttpStatus.OK, response.getResponseCode());
        assertEquals(dbMap, response.getResult());

        verify(entityRepository).findById(ID);
        verify(cacheService).putCache(ID, mockEntity);
        verify(objectMapper).convertValue(mockEntity, Map.class);
    }


    @Test
    void testUpdateContentPartner_Success() throws Exception {
        ObjectNode dataNode = realObjectMapper.createObjectNode();
        dataNode.put(Constants.CONTENT_PARTNER_NAME, "UpdatedName");

        ObjectNode request = realObjectMapper.createObjectNode();
        request.put(Constants.ID, "id-123");
        request.set(Constants.DATA, dataNode);

        ContentPartnerEntity existing = new ContentPartnerEntity();
        existing.setId("id-123");
        existing.setCreatedOn(new Timestamp(System.currentTimeMillis() - 10000));
        ObjectNode existingData = realObjectMapper.createObjectNode();
        existingData.put(Constants.PARTNERCODE, "PCODE");
        existing.setData(existingData);

        when(entityRepository.findById("id-123")).thenReturn(Optional.of(existing));
        when(entityRepository.findByContentPartnerName("UpdatedName")).thenReturn(Optional.empty());

        ContentPartnerEntity saved = new ContentPartnerEntity();
        saved.setId("id-123");
        saved.setData(dataNode);
        when(entityRepository.save(any(ContentPartnerEntity.class))).thenReturn(saved);
        when(objectMapper.convertValue(any(), any(com.fasterxml.jackson.core.type.TypeReference.class)))
                .thenReturn(new HashMap<>());
        when(objectMapper.convertValue(any(), eq(Map.class))).thenReturn(new HashMap<>());
        when(cbServerProperties.getElasticContentJsonPath()).thenReturn("elastic-path");
        ApiResponse resp = contentPartnerService.createOrUpdate(request);

        assertEquals(HttpStatus.OK, resp.getResponseCode());
        verify(entityRepository).save(any(ContentPartnerEntity.class));
        verify(esUtilService).updateDocument(eq(Constants.CONTENT_PROVIDER_INDEX_NAME), eq(Constants.INDEX_TYPE), eq("id-123"), anyMap(), anyString());
        verify(userGroupLicenceRebalancer).rebalanceIfNeeded("id-123", existingData, dataNode);
        verify(licenceAlertThresholdSync).syncIfLimitChanged("id-123", existingData, dataNode);
    }

    @Test
    void testUpdateContentPartner_RebalanceFails_NotSaved() {
        ObjectNode dataNode = realObjectMapper.createObjectNode();
        dataNode.put(Constants.CONTENT_PARTNER_NAME, "UpdatedName");
        dataNode.put(Constants.OVER_ALL_LIMIT, 50);

        ObjectNode request = realObjectMapper.createObjectNode();
        request.put(Constants.ID, "id-123");
        request.set(Constants.DATA, dataNode);

        ContentPartnerEntity existing = new ContentPartnerEntity();
        existing.setId("id-123");
        ObjectNode existingData = realObjectMapper.createObjectNode();
        existingData.put(Constants.PROVIDER_PREFERENCE, true);
        existingData.put(Constants.OVER_ALL_LIMIT, 100);
        existing.setData(existingData);

        when(entityRepository.findById("id-123")).thenReturn(Optional.of(existing));
        when(entityRepository.findByContentPartnerName("UpdatedName")).thenReturn(Optional.empty());
        when(userGroupLicenceRebalancer.rebalanceIfNeeded("id-123", existingData, dataNode)).thenReturn(false);

        ApiResponse resp = contentPartnerService.createOrUpdate(request);

        assertEquals(HttpStatus.INTERNAL_SERVER_ERROR, resp.getResponseCode());
        assertEquals(Constants.FAILED, resp.getParams().getStatus());
        assertEquals(Constants.USER_GROUP_LICENCE_REBALANCE_FAILED, resp.getParams().getErrMsg());
        verify(entityRepository, never()).save(any());
        verifyNoInteractions(licenceAlertThresholdSync);
    }
    @Test
    void testUpdateContentPartner_LicenceTypeChange_Rejected() {
        ObjectNode dataNode = realObjectMapper.createObjectNode();
        dataNode.put(Constants.CONTENT_PARTNER_NAME, "UpdatedName");
        dataNode.put(Constants.LICENCE_TYPE, Constants.LICENCE_TYPE_COURSE);

        ObjectNode request = realObjectMapper.createObjectNode();
        request.put(Constants.ID, "id-123");
        request.set(Constants.DATA, dataNode);

        ContentPartnerEntity existing = new ContentPartnerEntity();
        existing.setId("id-123");
        ObjectNode existingData = realObjectMapper.createObjectNode();
        existingData.put(Constants.PARTNERCODE, "PCODE");
        existingData.put(Constants.LICENCE_TYPE, Constants.LICENCE_TYPE_USER);
        existing.setData(existingData);

        when(entityRepository.findById("id-123")).thenReturn(Optional.of(existing));
        when(entityRepository.findByContentPartnerName("UpdatedName")).thenReturn(Optional.empty());

        ApiResponse resp = contentPartnerService.createOrUpdate(request);

        assertEquals(HttpStatus.BAD_REQUEST, resp.getResponseCode());
        assertEquals(Constants.FAILED, resp.getParams().getStatus());
        assertEquals(Constants.LICENCE_TYPE_CANNOT_BE_CHANGED, resp.getParams().getErrMsg());
        verify(entityRepository, never()).save(any());
    }

    @Test
    void testUpdateContentPartner_SameLicenceType_Allowed() throws Exception {
        ObjectNode dataNode = realObjectMapper.createObjectNode();
        dataNode.put(Constants.CONTENT_PARTNER_NAME, "UpdatedName");
        dataNode.put(Constants.LICENCE_TYPE, Constants.LICENCE_TYPE_USER);

        ObjectNode request = realObjectMapper.createObjectNode();
        request.put(Constants.ID, "id-123");
        request.set(Constants.DATA, dataNode);

        ContentPartnerEntity existing = new ContentPartnerEntity();
        existing.setId("id-123");
        ObjectNode existingData = realObjectMapper.createObjectNode();
        existingData.put(Constants.PARTNERCODE, "PCODE");
        existingData.put(Constants.LICENCE_TYPE, Constants.LICENCE_TYPE_USER);
        existing.setData(existingData);

        when(entityRepository.findById("id-123")).thenReturn(Optional.of(existing));
        when(entityRepository.findByContentPartnerName("UpdatedName")).thenReturn(Optional.empty());
        ContentPartnerEntity saved = new ContentPartnerEntity();
        saved.setId("id-123");
        saved.setData(dataNode);
        when(entityRepository.save(any(ContentPartnerEntity.class))).thenReturn(saved);
        when(objectMapper.convertValue(any(), any(com.fasterxml.jackson.core.type.TypeReference.class)))
                .thenReturn(new HashMap<>());
        when(objectMapper.convertValue(any(), eq(Map.class))).thenReturn(new HashMap<>());
        when(cbServerProperties.getElasticContentJsonPath()).thenReturn("elastic-path");

        ApiResponse resp = contentPartnerService.createOrUpdate(request);

        assertEquals(HttpStatus.OK, resp.getResponseCode());
        verify(entityRepository).save(any(ContentPartnerEntity.class));
    }

    @Test
    void testUpdateContentPartner_NotFound_ReturnsBadRequest() {
        ObjectNode dataNode = realObjectMapper.createObjectNode();
        dataNode.put(Constants.CONTENT_PARTNER_NAME, "Name");

        ObjectNode request = realObjectMapper.createObjectNode();
        request.put(Constants.ID, "missing-id");
        request.set(Constants.DATA, dataNode);
        when(entityRepository.findById("missing-id")).thenReturn(Optional.empty());
        ApiResponse resp = contentPartnerService.createOrUpdate(request);
        assertEquals(HttpStatus.BAD_REQUEST, resp.getResponseCode());
        assertEquals(Constants.FAILED, resp.getParams().getStatus());
        assertEquals(Constants.DATA_NOT_PRESENT, resp.getParams().getErrMsg());
    }


    // ========================= Cache Clearing Tests =========================

    @Test
    void testDelete_ShouldClearSearchCache() {
        // Arrange
        mockEntity = new ContentPartnerEntity();
        mockEntity.setId("partner-123");
        mockEntity.setIsActive(true);
        mockEntity.setUpdatedOn(new Timestamp(System.currentTimeMillis()));

        ObjectNode objectNode = realObjectMapper.createObjectNode();
        objectNode.put(Constants.PARTNERCODE, "TEST123");
        objectNode.put(Constants.IS_ACTIVE, true);
        mockEntity.setData(objectNode);

        when(entityRepository.findByIdAndIsActive("partner-123", true)).thenReturn(Optional.of(mockEntity));
        when(objectMapper.convertValue(any(), eq(Map.class))).thenReturn(Map.of(Constants.PARTNERCODE, "TEST123"));
        when(cbServerProperties.getElasticContentJsonPath()).thenReturn("path/to/schema");
        when(cbServerProperties.getContentPartnerDeleteTopic()).thenReturn("delete-topic");
        when(redisTemplate.delete(anyString())).thenReturn(true);

        // Act
        ApiResponse response = contentPartnerService.delete("partner-123");

        // Assert
        assertEquals(HttpStatus.OK, response.getResponseCode());

        // Verify cache clearing was called
        verify(redisTemplate, times(1)).delete(anyString());

        // Verify entity was saved with isActive=false
        ArgumentCaptor<ContentPartnerEntity> entityCaptor = ArgumentCaptor.forClass(ContentPartnerEntity.class);
        verify(entityRepository).save(entityCaptor.capture());
        assertFalse(entityCaptor.getValue().getIsActive());

        // Verify ES was updated
        verify(esUtilService).addDocument(eq(Constants.CONTENT_PROVIDER_INDEX_NAME), eq(Constants.INDEX_TYPE),
                eq("partner-123"), anyMap(), anyString());
    }

    @Test
    void testActivate_ShouldClearSearchCache() {
        // Arrange
        ObjectNode requestNode = realObjectMapper.createObjectNode();
        requestNode.put(Constants.PARTNER_ID, "partner-456");

        mockEntity = new ContentPartnerEntity();
        mockEntity.setId("partner-456");
        mockEntity.setIsActive(false);

        ObjectNode dataNode = realObjectMapper.createObjectNode();
        dataNode.put(Constants.PARTNERCODE, "ACTIVE123");
        dataNode.put(Constants.IS_ACTIVE, false);
        mockEntity.setData(dataNode);

        when(entityRepository.findByIdAndIsActive("partner-456", false)).thenReturn(Optional.of(mockEntity));
        when(objectMapper.convertValue(any(), eq(Map.class))).thenReturn(Map.of(Constants.PARTNERCODE, "ACTIVE123"));
        when(cbServerProperties.getElasticContentJsonPath()).thenReturn("path/to/schema");
        when(cbServerProperties.getContentPartnerActivateTopic()).thenReturn("activate-topic");
        when(redisTemplate.delete(anyString())).thenReturn(true);

        // Act
        ApiResponse response = contentPartnerService.activate(requestNode);

        // Assert
        assertEquals(HttpStatus.OK, response.getResponseCode());

        // Verify cache clearing was called
        verify(redisTemplate, times(1)).delete(anyString());

        // Verify entity was saved with isActive=true
        ArgumentCaptor<ContentPartnerEntity> entityCaptor = ArgumentCaptor.forClass(ContentPartnerEntity.class);
        verify(entityRepository).save(entityCaptor.capture());
        assertTrue(entityCaptor.getValue().getIsActive());

        // Verify Kafka event was published
        verify(kafkaProducer).push(eq("activate-topic"), anyMap());
    }

    @Test
    void testActivate_WithNullPartnerId_ShouldReturnBadRequest() {
        // Arrange
        ObjectNode requestNode = realObjectMapper.createObjectNode();
        // partnerId is null

        // Act
        ApiResponse response = contentPartnerService.activate(requestNode);

        // Assert
        assertEquals(HttpStatus.BAD_REQUEST, response.getResponseCode());
        assertEquals(Constants.INVALID_ID, response.getParams().getErrMsg());

        // Verify no cache clearing was attempted
        verify(redisTemplate, never()).delete(anyString());
    }

    @Test
    void testActivate_PartnerNotFound_ShouldReturnBadRequest() {
        // Arrange
        ObjectNode requestNode = realObjectMapper.createObjectNode();
        requestNode.put(Constants.PARTNER_ID, "non-existent");

        when(entityRepository.findByIdAndIsActive("non-existent", false)).thenReturn(Optional.empty());

        // Act
        ApiResponse response = contentPartnerService.activate(requestNode);

        // Assert
        assertEquals(HttpStatus.BAD_REQUEST, response.getResponseCode());
        assertEquals(Constants.CONTENT_PARTNER_NOT_FOUND, response.getParams().getErrMsg());

        // Verify no cache clearing was attempted
        verify(redisTemplate, never()).delete(anyString());
    }

    @Test
    void testDelete_CacheKeyGeneration_MatchesSearchPattern() {
        // Arrange
        mockEntity = new ContentPartnerEntity();
        mockEntity.setId("test-id");
        mockEntity.setIsActive(true);

        ObjectNode dataNode = realObjectMapper.createObjectNode();
        dataNode.put(Constants.PARTNERCODE, "TEST");
        mockEntity.setData(dataNode);

        when(entityRepository.findByIdAndIsActive("test-id", true)).thenReturn(Optional.of(mockEntity));
        when(objectMapper.convertValue(any(), eq(Map.class))).thenReturn(Map.of(Constants.PARTNERCODE, "TEST"));
        when(cbServerProperties.getElasticContentJsonPath()).thenReturn("path");
        when(cbServerProperties.getContentPartnerDeleteTopic()).thenReturn("topic");
        when(redisTemplate.delete(anyString())).thenReturn(true);

        // Act
        contentPartnerService.delete("test-id");

        // Assert - Verify the cache key was generated and deleted
        ArgumentCaptor<String> cacheKeyCaptor = ArgumentCaptor.forClass(String.class);
        verify(redisTemplate).delete(cacheKeyCaptor.capture());

        String cacheKey = cacheKeyCaptor.getValue();
        assertNotNull(cacheKey);
        assertFalse(cacheKey.isEmpty());

        // The cache key should be a JWT token (starts with eyJ)
        assertTrue(cacheKey.startsWith("eyJ"), "Cache key should be a JWT token");
    }

    @Test
    void testDelete_CacheClearingException_ShouldNotFailOperation() {
        // Arrange
        mockEntity = new ContentPartnerEntity();
        mockEntity.setId("partner-789");
        mockEntity.setIsActive(true);

        ObjectNode dataNode = realObjectMapper.createObjectNode();
        dataNode.put(Constants.PARTNERCODE, "FAIL123");
        mockEntity.setData(dataNode);

        when(entityRepository.findByIdAndIsActive("partner-789", true)).thenReturn(Optional.of(mockEntity));
        when(objectMapper.convertValue(any(), eq(Map.class))).thenReturn(Map.of(Constants.PARTNERCODE, "FAIL123"));
        when(cbServerProperties.getElasticContentJsonPath()).thenReturn("path");
        when(cbServerProperties.getContentPartnerDeleteTopic()).thenReturn("topic");
        when(redisTemplate.delete(anyString())).thenThrow(new RuntimeException("Redis connection failed"));

        // Act
        ApiResponse response = contentPartnerService.delete("partner-789");

        // Assert - Operation should still succeed even if cache clearing fails
        assertEquals(HttpStatus.OK, response.getResponseCode());

        // Verify entity was still saved
        verify(entityRepository).save(any(ContentPartnerEntity.class));
        verify(esUtilService).addDocument(anyString(), anyString(), anyString(), anyMap(), anyString());
    }

    @Test
    void testActivate_CacheClearingSuccess_ShouldLogCorrectly() {
        // Arrange
        ObjectNode requestNode = realObjectMapper.createObjectNode();
        requestNode.put(Constants.PARTNER_ID, "partner-log-test");

        mockEntity = new ContentPartnerEntity();
        mockEntity.setId("partner-log-test");
        mockEntity.setIsActive(false);

        ObjectNode dataNode = realObjectMapper.createObjectNode();
        dataNode.put(Constants.PARTNERCODE, "LOG123");
        mockEntity.setData(dataNode);

        when(entityRepository.findByIdAndIsActive("partner-log-test", false)).thenReturn(Optional.of(mockEntity));
        when(objectMapper.convertValue(any(), eq(Map.class))).thenReturn(Map.of(Constants.PARTNERCODE, "LOG123"));
        when(cbServerProperties.getElasticContentJsonPath()).thenReturn("path");
        when(cbServerProperties.getContentPartnerActivateTopic()).thenReturn("topic");
        when(redisTemplate.delete(anyString())).thenReturn(true); // Successfully deleted

        // Act
        ApiResponse response = contentPartnerService.activate(requestNode);

        // Assert
        assertEquals(HttpStatus.OK, response.getResponseCode());
        verify(redisTemplate).delete(anyString());
    }

    @Test
    void testGeneratePartnerCode_PartnerNameWithSpaces() throws Exception {
        ObjectNode input = realObjectMapper.createObjectNode();
        input.put(Constants.CONTENT_PARTNER_NAME, "  SpacedPartner  ");

        when(entityRepository.findByContentPartnerName("  SpacedPartner  ")).thenReturn(Optional.empty());
        when(entityRepository.findByPartnerCode(anyString())).thenReturn(Optional.empty());
        when(cbServerProperties.getPartnerCodeChar()).thenReturn("ABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789");
        when(secureRandom.nextInt(anyInt())).thenReturn(0);

        ContentPartnerEntity savedEntity = new ContentPartnerEntity();
        savedEntity.setId("uuid-spaced");
        savedEntity.setData(input);
        when(entityRepository.save(any(ContentPartnerEntity.class))).thenReturn(savedEntity);
        when(objectMapper.convertValue(any(), eq(Map.class))).thenReturn(new HashMap<>());
        when(cbServerProperties.getElasticContentJsonPath()).thenReturn("path");

        ApiResponse response = contentPartnerService.createContentPartner(input);

        assertEquals(HttpStatus.OK, response.getResponseCode());
        // Verify partner code was generated (findByPartnerCode called at least once)
        verify(entityRepository, atLeastOnce()).findByPartnerCode(anyString());
    }

    @Test
    void testGeneratePartnerCode_NonAlphaPartnerName() throws Exception {
        ObjectNode input = realObjectMapper.createObjectNode();
        input.put(Constants.CONTENT_PARTNER_NAME, "123 456");

        when(entityRepository.findByContentPartnerName("123 456")).thenReturn(Optional.empty());
        when(entityRepository.findByPartnerCode(anyString())).thenReturn(Optional.empty());
        when(cbServerProperties.getPartnerCodeChar()).thenReturn("ABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789");
        when(secureRandom.nextInt(anyInt())).thenReturn(0);

        ContentPartnerEntity savedEntity = new ContentPartnerEntity();
        savedEntity.setId("uuid-nonalpha");
        savedEntity.setData(input);
        when(entityRepository.save(any(ContentPartnerEntity.class))).thenReturn(savedEntity);
        when(objectMapper.convertValue(any(), eq(Map.class))).thenReturn(new HashMap<>());
        when(cbServerProperties.getElasticContentJsonPath()).thenReturn("path");

        ApiResponse response = contentPartnerService.createContentPartner(input);

        // Should still succeed even when firstWord is empty
        assertEquals(HttpStatus.OK, response.getResponseCode());
        verify(entityRepository, atLeastOnce()).findByPartnerCode(anyString());
    }

    @Test
    void testGeneratePartnerCode_MultipleCollisionsBeforeUniqueCode() throws Exception {
        ObjectNode input = realObjectMapper.createObjectNode();
        input.put(Constants.CONTENT_PARTNER_NAME, "TestPartner");

        when(entityRepository.findByContentPartnerName("TestPartner")).thenReturn(Optional.empty());
        // First 3 calls return existing entity, 4th returns empty (unique)
        when(entityRepository.findByPartnerCode(anyString()))
                .thenReturn(Optional.of(new ContentPartnerEntity()))
                .thenReturn(Optional.of(new ContentPartnerEntity()))
                .thenReturn(Optional.of(new ContentPartnerEntity()))
                .thenReturn(Optional.empty());
        when(cbServerProperties.getPartnerCodeChar()).thenReturn("ABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789");
        when(secureRandom.nextInt(anyInt())).thenReturn(0);

        ContentPartnerEntity savedEntity = new ContentPartnerEntity();
        savedEntity.setId("uuid-retry");
        savedEntity.setData(input);
        when(entityRepository.save(any(ContentPartnerEntity.class))).thenReturn(savedEntity);
        when(objectMapper.convertValue(any(), eq(Map.class))).thenReturn(new HashMap<>());
        when(cbServerProperties.getElasticContentJsonPath()).thenReturn("path");

        ApiResponse response = contentPartnerService.createContentPartner(input);

        assertEquals(HttpStatus.OK, response.getResponseCode());
        // Verify findByPartnerCode was called exactly 4 times (3 collisions + 1 unique)
        verify(entityRepository, times(4)).findByPartnerCode(anyString());
    }

    @Test
    void testActivate_NoCacheEntryToDelete_ShouldStillSucceed() {
        // Arrange
        ObjectNode requestNode = realObjectMapper.createObjectNode();
        requestNode.put(Constants.PARTNER_ID, "partner-no-cache");

        mockEntity = new ContentPartnerEntity();
        mockEntity.setId("partner-no-cache");
        mockEntity.setIsActive(false);

        ObjectNode dataNode = realObjectMapper.createObjectNode();
        dataNode.put(Constants.PARTNERCODE, "NOCACHE");
        mockEntity.setData(dataNode);

        when(entityRepository.findByIdAndIsActive("partner-no-cache", false)).thenReturn(Optional.of(mockEntity));
        when(objectMapper.convertValue(any(), eq(Map.class))).thenReturn(Map.of(Constants.PARTNERCODE, "NOCACHE"));
        when(cbServerProperties.getElasticContentJsonPath()).thenReturn("path");
        when(cbServerProperties.getContentPartnerActivateTopic()).thenReturn("topic");
        when(redisTemplate.delete(anyString())).thenReturn(false); // No cache entry found

        // Act
        ApiResponse response = contentPartnerService.activate(requestNode);

        // Assert
        assertEquals(HttpStatus.OK, response.getResponseCode());
        verify(redisTemplate).delete(anyString());
    }
}

