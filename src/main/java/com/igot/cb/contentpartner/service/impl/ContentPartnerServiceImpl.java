package com.igot.cb.contentpartner.service.impl;

import com.auth0.jwt.JWT;
import com.auth0.jwt.algorithms.Algorithm;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.igot.cb.contentpartner.entity.ContentPartnerEntity;
import com.igot.cb.contentpartner.repository.ContentPartnerRepository;
import com.igot.cb.contentpartner.service.ContentPartnerService;
import com.igot.cb.playlist.util.ProjectUtil;
import com.igot.cb.pores.cache.CacheService;
import com.igot.cb.pores.elasticsearch.dto.SearchCriteria;
import com.igot.cb.pores.elasticsearch.dto.SearchResult;
import com.igot.cb.pores.elasticsearch.service.EsUtilService;
import com.igot.cb.pores.util.ApiResponse;
import com.igot.cb.pores.util.CbServerProperties;
import com.igot.cb.pores.util.Constants;
import com.igot.cb.pores.util.PayloadValidation;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.util.ObjectUtils;
import com.igot.cb.producer.Producer;
import java.security.SecureRandom;
import java.sql.Timestamp;
import java.util.*;
import java.util.concurrent.TimeUnit;

@Service
@Slf4j
public class ContentPartnerServiceImpl implements ContentPartnerService {

    private final PayloadValidation payloadValidation;
    private final ContentPartnerRepository entityRepository;
    private final ObjectMapper objectMapper;
    private final EsUtilService esUtilService;
    private final CacheService cacheService;
    private final RedisTemplate<String, SearchResult> redisTemplate;
    private final CbServerProperties cbServerProperties;
    private final SecureRandom secureRandom;
    private final Producer kafkaProducer;
    private final UserGroupLicenceRebalancer userGroupLicenceRebalancer;
    private final LicenceAlertThresholdSync licenceAlertThresholdSync;

    @Value("${search.result.redis.ttl}")
    private long searchResultRedisTtl;

    public ContentPartnerServiceImpl(
            PayloadValidation payloadValidation,
            ContentPartnerRepository entityRepository,
            ObjectMapper objectMapper,
            EsUtilService esUtilService,
            CacheService cacheService,
            RedisTemplate<String, SearchResult> redisTemplate,
            CbServerProperties cbServerProperties,
            SecureRandom secureRandom,
            Producer kafkaProducer,
            UserGroupLicenceRebalancer userGroupLicenceRebalancer,
            LicenceAlertThresholdSync licenceAlertThresholdSync) {
        this.payloadValidation = payloadValidation;
        this.entityRepository = entityRepository;
        this.objectMapper = objectMapper;
        this.esUtilService = esUtilService;
        this.cacheService = cacheService;
        this.redisTemplate = redisTemplate;
        this.cbServerProperties = cbServerProperties;
        this.secureRandom = secureRandom;
        this.kafkaProducer = kafkaProducer;
        this.userGroupLicenceRebalancer = userGroupLicenceRebalancer;
        this.licenceAlertThresholdSync = licenceAlertThresholdSync;
    }

    @Override
    public ApiResponse createOrUpdate(JsonNode partnerDetails) {
        log.info("ContentPartnerServiceImpl::createOrUpdate:inside");
        ApiResponse response = new ApiResponse();
        try {
            if (partnerDetails.get(Constants.ID) == null) {
                response = createContentPartner(partnerDetails);
            } else {
                response = updateContentPartner(partnerDetails);
            }
            return response;
        } catch (Exception e) {
            response.getParams().setErrMsg(e.getMessage());
            response.getParams().setStatus(Constants.FAILED);
            response.setResponseCode(HttpStatus.INTERNAL_SERVER_ERROR);
            return response;
        }
    }

    private ApiResponse updateContentPartner(JsonNode partnerDetails) {
        log.info("ContentPartnerServiceImpl::createContentPartner");
        ApiResponse response = ProjectUtil.createDefaultResponse(Constants.API_PARTNER_UPDATE);
        JsonNode data = partnerDetails.get(Constants.DATA);
        payloadValidation.validatePayload(Constants.PAYLOAD_VALIDATION_FILE_CONTENT_PROVIDER, data);
        String partnerName = partnerDetails.path(Constants.DATA).get(Constants.CONTENT_PARTNER_NAME).asText();
        String existingId = partnerDetails.get("id").asText();
        Optional<ContentPartnerEntity> content = entityRepository.findById(existingId);
        if (content.isPresent()) {
            if (entityRepository.findByContentPartnerName(partnerName).filter(entity -> !entity.getId().equals(existingId)).isPresent()) {
                response.getParams().setErrMsg(Constants.CONTENT_PARTNER_NAME_ALREADY_PRESENT);
                response.getParams().setStatus(Constants.FAILED);
                response.setResponseCode(HttpStatus.BAD_REQUEST);
                return response;
            }
            ContentPartnerEntity jsonEntity = content.get();
            String existingLicenceType = jsonEntity.getData().path(Constants.LICENCE_TYPE).asText(null);
            JsonNode incomingLicenceType = data.get(Constants.LICENCE_TYPE);
            if (StringUtils.isNotBlank(existingLicenceType) && incomingLicenceType != null && !incomingLicenceType.isNull()
                    && !existingLicenceType.equals(incomingLicenceType.asText())) {
                response.getParams().setErrMsg(Constants.LICENCE_TYPE_CANNOT_BE_CHANGED);
                response.getParams().setStatus(Constants.FAILED);
                response.setResponseCode(HttpStatus.BAD_REQUEST);
                return response;
            }
            if (!userGroupLicenceRebalancer.rebalanceIfNeeded(existingId, jsonEntity.getData(), data)) {
                response.getParams().setErrMsg(Constants.USER_GROUP_LICENCE_REBALANCE_FAILED);
                response.getParams().setStatus(Constants.FAILED);
                response.setResponseCode(HttpStatus.INTERNAL_SERVER_ERROR);
                return response;
            }
            licenceAlertThresholdSync.syncIfLimitChanged(existingId, jsonEntity.getData(), data);
            String partnerCode = jsonEntity.getData().path(Constants.PARTNERCODE).asText();
            createContentPartnerEntity(jsonEntity, partnerDetails);
            ContentPartnerEntity updateJsonEntity = entityRepository.save(jsonEntity);
            if (!ObjectUtils.isEmpty(updateJsonEntity)) {
                Map<String, Object> jsonMap =
                        objectMapper.convertValue(updateJsonEntity.getData(), new TypeReference<Map<String, Object>>() {
                        });
                esUtilService.updateDocument(Constants.CONTENT_PROVIDER_INDEX_NAME, Constants.INDEX_TYPE, existingId, jsonMap, cbServerProperties.getElasticContentJsonPath());
                Map<String, Object> result = objectMapper.convertValue(updateJsonEntity, Map.class);

                clearPartnerCache(jsonMap, partnerCode, updateJsonEntity.getId());
                log.info(Constants.UPDATED_CONTENT_PARTNER);
                response.setResult(result);
                response.setResponseCode(HttpStatus.OK);
            }
        } else {
            response.getParams().setErrMsg(Constants.DATA_NOT_PRESENT);
            response.getParams().setStatus(Constants.FAILED);
            response.setResponseCode(HttpStatus.BAD_REQUEST);
        }
        return response;
    }

    /**
     * After an update, clears the partner's cached entries (old partnerCode and id) and the search cache.
     */
    private void clearPartnerCache(Map<String, Object> jsonMap, String partnerCode, String partnerId) {
        if (jsonMap != null && StringUtils.isNotBlank((String) jsonMap.get(Constants.PARTNERCODE))) {
            log.info(Constants.CONTENT_PARTNER_UPDATE_CACHE_DELETE, jsonMap.get(Constants.PARTNERCODE));
            if (StringUtils.isNotBlank(partnerCode)) {
                cacheService.deleteCache(partnerCode);
            }
            cacheService.deleteCache(partnerId);
            // Clear search-related Redis cache
            clearSearchCache();
        }
    }

    private void createContentPartnerEntity(ContentPartnerEntity jsonEntity,JsonNode partnerDetails) {
        Timestamp currentTime = new Timestamp(System.currentTimeMillis());
        jsonEntity.setUpdatedOn(currentTime);
        jsonEntity.setIsActive(Constants.ACTIVE_STATUS);
        jsonEntity.setTrasformContentJson(partnerDetails.get(Constants.TRANSFORM_CONTENT_JSON));
        jsonEntity.setTransformProgressJson(partnerDetails.get(Constants.TRANSFORM_PROGRESS_JSON));
        jsonEntity.setCertificateTemplateUrl(partnerDetails.path(Constants.CERTIFICATE_TEMPLATE_URL).asText(" "));
        jsonEntity.setServiceRegistryDetails(partnerDetails.get(Constants.SERVICE_REGISTRY_DETAILS));
        jsonEntity.setContentFileValidation(partnerDetails.get(Constants.CONTENT_FILE_VALIDATION));
        jsonEntity.setTransformContentViaApi(partnerDetails.get(Constants.TRANSFORM_CONTENT_VIA_API));
        jsonEntity.setTransformProgressViaApi(partnerDetails.get(Constants.TRANSFORM_PROGRESS_VIA_API));
        ObjectNode objectNode = (ObjectNode) partnerDetails;
        objectNode.remove(Constants.TRANSFORM_CONTENT_JSON);
        objectNode.remove(Constants.TRANSFORM_PROGRESS_JSON);
        objectNode.remove(Constants.CERTIFICATE_TEMPLATE_URL);
        objectNode.remove(Constants.ID);
        objectNode.remove(Constants.CONTENT_FILE_VALIDATION);
        objectNode.remove(Constants.TRANSFORM_CONTENT_VIA_API);
        objectNode.remove(Constants.TRANSFORM_PROGRESS_VIA_API);
        ObjectNode dataNode = (ObjectNode) objectNode.remove(Constants.DATA);
        dataNode.put(Constants.CREATED_ON, String.valueOf(jsonEntity.getCreatedOn()));
        dataNode.put(Constants.UPDATED_ON, String.valueOf(currentTime));
        ((ObjectNode) partnerDetails).put(Constants.DOCUMENT_UPLOADED_DATE, partnerDetails.path(Constants.DOCUMENT_UPLOADED_DATE).asText(""));
        dataNode.put(Constants.IS_ACTIVE, Constants.ACTIVE_STATUS);
        updateOtherDetailsWithDefaultValue(dataNode,jsonEntity);
        addSearchTags(dataNode);
        jsonEntity.setData(dataNode);
    }

    private void updateOtherDetailsWithDefaultValue(ObjectNode dataNode, ContentPartnerEntity content) {
        ObjectNode existingData = (ObjectNode) content.getData();

        existingData.fieldNames().forEachRemaining(field -> {
            if (dataNode.path(field).isMissingNode()) {
                dataNode.set(field, existingData.get(field));
            }
        });
    }

    @Override
    public ApiResponse createContentPartner(JsonNode partnerDetails) {
        log.info("ContentPartnerServiceImpl::createContentPartner");
        ApiResponse response = ProjectUtil.createDefaultResponse(Constants.API_PARTNER_CREATE);
        Timestamp currentTime = new Timestamp(System.currentTimeMillis());
        log.info("Payload for validation: {}", partnerDetails);
        String partnerName = partnerDetails.path(Constants.CONTENT_PARTNER_NAME).asText();
        String id = null;
        String partnerCode = null;
        if (partnerDetails != null && partnerDetails.hasNonNull(Constants.ID)) {
            id = partnerDetails.path(Constants.ID).asText();
            partnerCode = partnerDetails.path(Constants.APPLICATION_ID).asText("");
            payloadValidation.validatePayload(Constants.CONTENT_PARTNER_FILE_JSON, partnerDetails);
        } else {
            id = UUID.randomUUID().toString();
            partnerCode = generatePartnerCode(partnerName);
            payloadValidation.validatePayload(Constants.PAYLOAD_VALIDATION_FILE_CONTENT_PROVIDER, partnerDetails);
        }
        Optional<ContentPartnerEntity> existingByName = entityRepository.findByContentPartnerName(partnerName);
        if (existingByName.isPresent()) {
            response.getParams().setErrMsg(Constants.CONTENT_PARTNER_NAME_ALREADY_PRESENT);
            response.getParams().setStatus(Constants.FAILED);
            response.setResponseCode(HttpStatus.BAD_REQUEST);
            return response;
        }
        ((ObjectNode) partnerDetails).put(Constants.PARTNERCODE, partnerCode);
        ((ObjectNode) partnerDetails).put(Constants.ID, id);
        ((ObjectNode) partnerDetails).put(Constants.IS_ACTIVE, Constants.ACTIVE_STATUS);
        ((ObjectNode) partnerDetails).put(Constants.TOTAL_COURSES_COUNT, 0);
        ((ObjectNode) partnerDetails).put(Constants.DRAFT_COURSES_COUNT, 0);
        ((ObjectNode) partnerDetails).put(Constants.LIVE_COURSES_COUNT, 0);
        ((ObjectNode) partnerDetails).put(Constants.OVER_ALL_LIMIT, 0);
        ((ObjectNode) partnerDetails).put(Constants.USER_WISE_LIMIT_ENABLED, Constants.IN_ACTIVE_STATUS);
        ((ObjectNode) partnerDetails).put(Constants.CONCURRENT_LIMIT_ENABLED, Constants.IN_ACTIVE_STATUS);
        // liscenceType is intentionally left unset here - it is configured later via update and,
        // once set, must not be changed (see updateContentPartner).
        ((ObjectNode) partnerDetails).put(Constants.LICENCE_CONSUMED_COUNT, 0);
        ((ObjectNode) partnerDetails).put(Constants.ADD_KARMA_POINT_ENABLED, Constants.IN_ACTIVE_STATUS);
        ((ObjectNode) partnerDetails).put(Constants.IS_AUTHENTICATE, Constants.IN_ACTIVE_STATUS);
        ObjectNode node = (ObjectNode) partnerDetails;
        if (!node.has(Constants.PROVIDER_TIPS)) {
            node.putArray(Constants.PROVIDER_TIPS);
        }
        ((ObjectNode) partnerDetails).put(Constants.CREATED_ON, String.valueOf(currentTime));
        ((ObjectNode) partnerDetails).put(Constants.UPDATED_ON, String.valueOf(currentTime));
        ((ObjectNode) partnerDetails).put(Constants.DOCUMENT_UPLOADED_DATE, partnerDetails.path(Constants.DOCUMENT_UPLOADED_DATE).asText(""));
        ((ObjectNode) partnerDetails).put(Constants.PROVIDER_TYPE, Constants.EXTERNAL);
        ((ObjectNode) partnerDetails).put(Constants.IS_TRAINING_INSTITUTE, Constants.ACTIVE_STATUS_FALSE);
        ((ObjectNode) partnerDetails).remove(Constants.APPLICATION_ID);
        ContentPartnerEntity contentPartnerEntity = new ContentPartnerEntity();
        contentPartnerEntity.setId(id);
        contentPartnerEntity.setCreatedOn(currentTime);
        contentPartnerEntity.setUpdatedOn(currentTime);
        contentPartnerEntity.setIsActive(Constants.ACTIVE_STATUS);
        contentPartnerEntity.setCertificateTemplateUrl(partnerDetails.path(Constants.CERTIFICATE_TEMPLATE_URL).asText(" "));
        addSearchTags(partnerDetails);
        contentPartnerEntity.setData(partnerDetails);
        ContentPartnerEntity saveJsonEntity = entityRepository.save(contentPartnerEntity);
        Map<String, Object> map = objectMapper.convertValue(saveJsonEntity.getData(), Map.class);
        esUtilService.addDocument(Constants.CONTENT_PROVIDER_INDEX_NAME, Constants.INDEX_TYPE, id, map, cbServerProperties.getElasticContentJsonPath());
        Map<String, Object> result = objectMapper.convertValue(saveJsonEntity, Map.class);
        cacheService.putCache(saveJsonEntity.getId(), result);
        // Clear search-related Redis cache
        clearSearchCache();
        log.info(Constants.CONTENT_PARTNER_CREATED);
        response.setResult(result);
        response.setResponseCode(HttpStatus.OK);
        return response;
    }

    private String generatePartnerCode(String partnerName) {
        String firstWord = partnerName.trim().split("\\s+")[0].toUpperCase().replaceAll("[^A-Z]", "");
        String partnerCode;
        do {
            StringBuilder randomCode = new StringBuilder(5);
            for (int i = 0; i < 5; i++) {
                randomCode.append(cbServerProperties.getPartnerCodeChar().charAt(secureRandom.nextInt(cbServerProperties.getPartnerCodeChar().length())));
            }
            partnerCode = Constants.APPLICATION_ID_PREFIX + firstWord + "-" + randomCode;
        } while (entityRepository.findByPartnerCode(partnerCode).isPresent());
        return partnerCode;
    }

    private JsonNode addSearchTags(JsonNode formattedData) {
        List<String> searchTags = new ArrayList<>();

        // Preserve existing searchTags if present
        if (formattedData.has(Constants.SEARCHTAGS) && formattedData.get(Constants.SEARCHTAGS).isArray()) {
            ArrayNode existingSearchTags = (ArrayNode) formattedData.get(Constants.SEARCHTAGS);
            existingSearchTags.forEach(tag -> {
                if (tag.isTextual() && !tag.asText().isEmpty()) {
                    searchTags.add(tag.asText());
                }
            });
        }

        // Add contentPartnerName to searchTags
        if (formattedData.has("contentPartnerName")) {
            String partnerName = formattedData.get("contentPartnerName").textValue();
            if (StringUtils.isNotBlank(partnerName)) {
                if (!searchTags.contains(partnerName.toLowerCase())) {
                    searchTags.add(partnerName.toLowerCase());
                }
            }
        }

        ArrayNode searchTagsArray = objectMapper.valueToTree(searchTags);
        ((ObjectNode) formattedData).put("searchTags", searchTagsArray);
        return formattedData;
    }


    @Override
    public ApiResponse read(String id) {
        log.info("ContentPartnerServiceImpl::read:reading information about the content partner");
        ApiResponse response = ProjectUtil.createDefaultResponse(Constants.API_PARTNER_READ);
        if (StringUtils.isEmpty(id)) {
            response.getParams().setErrMsg(Constants.ID_NOT_FOUND);
            response.getParams().setStatus(Constants.FAILED);
            response.setResponseCode(HttpStatus.INTERNAL_SERVER_ERROR);
        }
        try {
            String cachedJson = cacheService.getCache(id);
            if (StringUtils.isNotEmpty(cachedJson)) {
                log.info("Record coming from redis cache");
                response.setResponseCode(HttpStatus.OK);
                response.setResult(objectMapper.readValue(cachedJson, new TypeReference<Map>() {
                }));
            } else {
                Optional<ContentPartnerEntity> entityOptional = entityRepository.findById(id);
                if (entityOptional.isPresent()) {
                    ContentPartnerEntity entity = entityOptional.get();
                    cacheService.putCache(id, entity);
                    log.info("Record coming from postgres db");
                    response.setResponseCode(HttpStatus.OK);
                    response.setResult(objectMapper.convertValue(entity, Map.class));
                } else {
                    response.getParams().setErrMsg(Constants.INVALID_ID);
                    response.getParams().setStatus(Constants.FAILED);
                    response.setResponseCode(HttpStatus.BAD_REQUEST);
                }
            }
        } catch (Exception e) {
            log.error("error while processing", e);
            response.getParams().setErrMsg(e.getMessage());
            response.getParams().setStatus(Constants.FAILED);
            response.setResponseCode(HttpStatus.INTERNAL_SERVER_ERROR);
        }
        return response;
    }

    @Override
    public ApiResponse searchEntity(SearchCriteria searchCriteria) {
        log.info("ContentPartnerServiceImpl::searchEntity:searching the content partner");
        String searchString = searchCriteria.getSearchString();
        ApiResponse response = ProjectUtil.createDefaultResponse(Constants.API_PARTNER_SEARCH);
        if (searchString != null && searchString.length() < 2) {
            response.getParams().setErrMsg("Minimum 3 characters are required to search");
            response.getParams().setStatus(Constants.FAILED);
            response.setResponseCode(HttpStatus.BAD_REQUEST);
            return response;
        }
        try {
            SearchResult cachedResult = redisTemplate.opsForValue()
                    .get(generateRedisJwtTokenKey(searchCriteria));
            
            SearchResult searchResult;
            if (cachedResult != null) {
                log.info("ContentPartnerServiceImpl::searchEntity: search result fetched from redis cache");
                searchResult = cachedResult;
            } else {
                log.info("ContentPartnerServiceImpl::searchEntity: executing elasticsearch query");
                searchResult = esUtilService.searchDocuments(Constants.CONTENT_PROVIDER_INDEX_NAME, searchCriteria);
                redisTemplate.opsForValue()
                        .set(generateRedisJwtTokenKey(searchCriteria), searchResult, searchResultRedisTtl, TimeUnit.SECONDS);
                log.info("ContentPartnerServiceImpl::searchEntity: search result stored in redis cache");
            }
            Map<String, Object> jsonMap =
                    objectMapper.convertValue(searchResult, new TypeReference<Map<String, Object>>() {
                    });
            response.setResult(jsonMap);
            response.setResponseCode(HttpStatus.OK);
        } catch (Exception e) {
            log.error("Error while processing to search", e);
            response.getParams().setErrMsg(e.getMessage());
            response.getParams().setStatus(Constants.FAILED);
            response.setResponseCode(HttpStatus.INTERNAL_SERVER_ERROR);
        }
        return response;
    }

    @Override
    public ApiResponse delete(String id) {
        log.info("ContentPartnerServiceImpl::delete:deleting the content partner");
        ApiResponse response=ProjectUtil.createDefaultResponse(Constants.API_PARTNER_DELETE);
        try {
            if (StringUtils.isNotEmpty(id)) {
                Optional<ContentPartnerEntity> entityOptional = entityRepository.findByIdAndIsActive(id,true);
                if (entityOptional.isPresent()) {
                    ContentPartnerEntity josnEntity = entityOptional.get();
                    Timestamp currentTime = new Timestamp(System.currentTimeMillis());
                    josnEntity.setUpdatedOn(currentTime);
                    josnEntity.setIsActive(Constants.ACTIVE_STATUS_FALSE);
                    ((ObjectNode) josnEntity.getData()).put(Constants.IS_ACTIVE, Constants.ACTIVE_STATUS_FALSE);
                    entityRepository.save(josnEntity);
                    Map<String, Object> event = new HashMap<>();
                    event.put(Constants.PARTNER_ID, id);
                    event.put(Constants.DELETED_ON, System.currentTimeMillis());
                    kafkaProducer.push(cbServerProperties.getContentPartnerDeleteTopic(), event);
                    Map<String, Object> map = objectMapper.convertValue(josnEntity.getData(), Map.class);
                    esUtilService.addDocument(Constants.CONTENT_PROVIDER_INDEX_NAME, Constants.INDEX_TYPE, id, map, cbServerProperties.getElasticContentJsonPath());
                    cacheService.deleteCache(id);
                    cacheService.deleteCache((String) map.get(Constants.PARTNERCODE));
                    // Clear search-related Redis cache
                    clearSearchCache();
                    Map<String,Object> map1=new HashMap<>();
                    map1.put(id,Constants.DELETED_SUCCESSFULLY);
                    response.setResponseCode(HttpStatus.OK);
                    response.setResult(map1);
                } else {
                    response.setResponseCode(HttpStatus.BAD_REQUEST);
                    response.getParams().setErrMsg(Constants.CONTENT_PARTNER_NOT_FOUND);
                }
            } else {
                response.setResponseCode(HttpStatus.BAD_REQUEST);
                response.getParams().setErrMsg(Constants.INVALID_ID);
            }
        } catch (Exception e) {
            log.error("Error deleting Entity with ID " + id + " " + e.getMessage());
            response.setResponseCode(HttpStatus.BAD_REQUEST);
            response.getParams().setErrMsg("Error deleting Entity with ID " + id + " " + e.getMessage());
        }
        return response;
    }

    @Override
    public ApiResponse getContentDetailsByPartnerCode(String partnercode) {
        log.info("CiosContentService:: ContentPartnerEntity: getContentDetailsByPartnerName {}",partnercode);
        try {
            ApiResponse response=ProjectUtil.createDefaultResponse(Constants.API_PARTNER_READ);
            ContentPartnerEntity entity=null;
            String cachedJson = cacheService.getCache(partnercode);
            if (StringUtils.isNotEmpty(cachedJson)) {
                log.info("Record coming from redis cache");
                response.setResponseCode(HttpStatus.OK);
                response.setResult(objectMapper.readValue(cachedJson, new TypeReference<Map>() {}));
            } else {
                Optional<ContentPartnerEntity> entityOptional = entityRepository.findByPartnerCode(partnercode);
                if (entityOptional.isPresent()) {
                    log.info("Record coming from postgres db");
                    entity = entityOptional.get();
                    cacheService.putCache(partnercode,entity);
                    response.setResponseCode(HttpStatus.OK);
                    response.setResult(objectMapper.convertValue(entity, Map.class));
                } else {
                    response.getParams().setErrMsg("Invalid name");
                    response.getParams().setStatus(Constants.FAILED);
                    response.setResponseCode(HttpStatus.BAD_REQUEST);
                }
            }
            return response;
        } catch (Exception e) {
            log.error("error while processing", e);
        }
        return null;
    }

    private String generateRedisJwtTokenKey(Object requestPayload) {
        if (requestPayload != null) {
            try {
                String reqJsonString = objectMapper.writeValueAsString(requestPayload);
                return JWT.create()
                        .withClaim(Constants.REQUEST_PAYLOAD, reqJsonString)
                        .sign(Algorithm.HMAC256(Constants.JWT_SECRET_KEY));
            } catch (JsonProcessingException e) {
                log.error("Error occurred while converting json object to json string", e);
            }
        }
        return "";
    }

    /**
     * Clear search-related Redis cache entry for content partner search.
     * Clears the specific search pattern used in the UI.
     */
    private void clearSearchCache() {
        try {
            String cacheKey = generateRedisJwtTokenKey(buildCommonSearchPatterns());
            if (StringUtils.isNotBlank(cacheKey)) {
                Boolean deleted = redisTemplate.delete(cacheKey);
                if (Boolean.TRUE.equals(deleted)) {
                    log.info("Cleared search cache entry from Redis after partner status change. Key: {}", cacheKey);
                } else {
                    log.debug("No search cache entry found to delete for key: {}", cacheKey);
                }
            }
        } catch (Exception e) {
            log.error("Error clearing search cache from Redis: {}", e.getMessage(), e);
        }
    }

    /**
     * Build common search patterns that are typically used and need cache invalidation.
     * IMPORTANT: Must include all fields (including nulls) to match exact JWT token.
     */
    private SearchCriteria buildCommonSearchPatterns() {
        SearchCriteria searchCriteria = new SearchCriteria();
        Map<String, Object> filterMap1 = new HashMap<>();
        filterMap1.put(Constants.PROVIDER_TYPE, Collections.singletonList(Constants.EXTERNAL));
        searchCriteria.setFilterCriteriaMap((HashMap<String, Object>) filterMap1);
        searchCriteria.setRequestedFields(null);
        searchCriteria.setPageNumber(0);
        searchCriteria.setPageSize(20);
        searchCriteria.setOrderBy(Constants.UPDATED_ON);
        searchCriteria.setOrderDirection(Constants.DESC);
        searchCriteria.setSearchString(null);
        searchCriteria.setFacets(Collections.singletonList(Constants.CONTENT_PARTNER_NAME));
        searchCriteria.setQuery(null);
        searchCriteria.setStartsWith(null);
        searchCriteria.setStartsWithField(null);
        return searchCriteria;
    }

    @Override
    public ApiResponse activate(JsonNode partnerDetails) {
        log.info("ContentPartnerServiceImpl::activate: activating the content partner");
        ApiResponse response = ProjectUtil.createDefaultResponse(Constants.API_PARTNER_ACTIVATE);
        String id = null;
        try {
            if (partnerDetails == null || partnerDetails.get(Constants.PARTNER_ID) == null) {
                response.setResponseCode(HttpStatus.BAD_REQUEST);
                response.getParams().setErrMsg(Constants.INVALID_ID);
                return response;
            }
            id = partnerDetails.get(Constants.PARTNER_ID).asText();
            Optional<ContentPartnerEntity> entityOptional = entityRepository.findByIdAndIsActive(id, false);
            if (entityOptional.isPresent()) {
                ContentPartnerEntity jsonEntity = entityOptional.get();
                Timestamp currentTime = new Timestamp(System.currentTimeMillis());
                jsonEntity.setUpdatedOn(currentTime);
                jsonEntity.setIsActive(Constants.ACTIVE_STATUS_TRUE);
                ((ObjectNode) jsonEntity.getData()).put(Constants.IS_ACTIVE, Constants.ACTIVE_STATUS_TRUE);
                entityRepository.save(jsonEntity);
                Map<String, Object> event = new HashMap<>();
                event.put(Constants.PARTNER_ID, id);
                event.put(Constants.ACTIVATED_ON, System.currentTimeMillis());
                kafkaProducer.push(cbServerProperties.getContentPartnerActivateTopic(), event);
                Map<String, Object> map = objectMapper.convertValue(jsonEntity.getData(), Map.class);
                esUtilService.addDocument(Constants.CONTENT_PROVIDER_INDEX_NAME, Constants.INDEX_TYPE, id, map, cbServerProperties.getElasticContentJsonPath());
                cacheService.deleteCache(id);
                cacheService.deleteCache((String) map.get(Constants.PARTNERCODE));
                // Clear search-related Redis cache
                clearSearchCache();
                Map<String, Object> result = new HashMap<>();
                result.put(id, Constants.ACTIVATED_SUCCESSFULLY);
                response.setResponseCode(HttpStatus.OK);
                response.setResult(result);
            } else {
                response.setResponseCode(HttpStatus.BAD_REQUEST);
                response.getParams().setErrMsg(Constants.CONTENT_PARTNER_NOT_FOUND);
            }
        } catch (Exception e) {
            log.error("Error activating Entity with ID {}", id, e);
            response.setResponseCode(HttpStatus.BAD_REQUEST);
            response.getParams().setErrMsg("Error activating Entity with ID " + id);
        }
        return response;
    }
}
