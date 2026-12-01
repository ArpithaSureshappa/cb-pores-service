package com.igot.cb.pores.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Field;
import java.util.Properties;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.mock.env.MockEnvironment;

/**
 * Covers the Content Partner V2 / LTI settings in CbServerProperties: accessors, the defaults declared
 * in the @Value expressions, overrides, and the values shipped in application.properties.
 */
class CbServerPropertiesV2Test {

    private String valueExpression(String fieldName) throws NoSuchFieldException {
        Field field = CbServerProperties.class.getDeclaredField(fieldName);
        return field.getAnnotation(Value.class).value();
    }

    private String resolve(String fieldName, MockEnvironment environment) throws NoSuchFieldException {
        return environment.resolvePlaceholders(valueExpression(fieldName));
    }

    private Properties applicationProperties() throws IOException {
        Properties properties = new Properties();
        try (InputStream in = getClass().getResourceAsStream("/application.properties")) {
            assertNotNull(in, "application.properties must be on the classpath");
            properties.load(in);
        }
        return properties;
    }

    @Test
    void accessorsStoreAndReturnV2AndLtiSettings() {
        CbServerProperties properties = new CbServerProperties();

        properties.setContentPartnerV2ValidationSchemaPath("/schema.json");
        properties.setContentPartnerV2CreateValidationSchemaPath("/create-schema.json");
        properties.setLtiVersion("1.3");
        properties.setLtiToolIssuer("https://issuer.example.com");
        properties.setContentPartnerSearchCacheKey("cache-key");

        assertEquals("/schema.json", properties.getContentPartnerV2ValidationSchemaPath());
        assertEquals("/create-schema.json", properties.getContentPartnerV2CreateValidationSchemaPath());
        assertEquals("1.3", properties.getLtiVersion());
        assertEquals("https://issuer.example.com", properties.getLtiToolIssuer());
        assertEquals("cache-key", properties.getContentPartnerSearchCacheKey());
    }

    @Test
    void defaultsApplyWhenPropertiesAreAbsent() throws NoSuchFieldException {
        MockEnvironment empty = new MockEnvironment();

        assertEquals("1.3", resolve("ltiVersion", empty));
        assertEquals("", resolve("ltiToolIssuer", empty));
        assertEquals(Constants.JWT_SECRET_KEY, resolve("contentPartnerSearchCacheKey", empty));
    }

    @Test
    void configuredPropertiesOverrideTheDefaults() throws NoSuchFieldException {
        MockEnvironment environment = new MockEnvironment()
                .withProperty("content.partner.v2.update.validation.schema.path", "/custom.json")
                .withProperty("content.partner.v2.create.validation.schema.path", "/custom-create.json")
                .withProperty("lti.version", "1.4")
                .withProperty("lti.tool.issuer", "https://issuer.example.com")
                .withProperty("content.partner.search.cache.key", "other-key");

        assertEquals("/custom.json", resolve("contentPartnerV2ValidationSchemaPath", environment));
        assertEquals("/custom-create.json", resolve("contentPartnerV2CreateValidationSchemaPath", environment));
        assertEquals("1.4", resolve("ltiVersion", environment));
        assertEquals("https://issuer.example.com", resolve("ltiToolIssuer", environment));
        assertEquals("other-key", resolve("contentPartnerSearchCacheKey", environment));
    }

    @Test
    void schemaPathPropertyHasNoDefaultSoItMustBeConfigured() throws NoSuchFieldException {
        assertEquals("${content.partner.v2.update.validation.schema.path}", valueExpression("contentPartnerV2ValidationSchemaPath"));
        assertEquals("${content.partner.v2.create.validation.schema.path}", valueExpression("contentPartnerV2CreateValidationSchemaPath"));
    }

    @Test
    void applicationPropertiesPointToExistingV2Schemas() throws IOException {
        Properties properties = applicationProperties();

        for (String key : new String[]{"content.partner.v2.update.validation.schema.path",
                "content.partner.v2.create.validation.schema.path"}) {
            String schemaPath = properties.getProperty(key);
            assertNotNull(schemaPath, key + " is not configured");
            assertNotNull(getClass().getResource(schemaPath), "Schema not found on classpath: " + schemaPath);
        }
    }

    @Test
    void applicationPropertiesKeepV2CacheKeyEqualToV1() throws IOException {
        Properties properties = applicationProperties();

        assertEquals(Constants.JWT_SECRET_KEY, properties.getProperty("content.partner.search.cache.key"));
        assertEquals("1.3", properties.getProperty("lti.version"));
    }

    @Test
    void deploymentIdIsNotConfigurable() throws IOException {
        assertThrows(NoSuchFieldException.class, () -> CbServerProperties.class.getDeclaredField("ltiDeploymentId"));
        assertThrows(NoSuchMethodException.class, () -> CbServerProperties.class.getMethod("getLtiDeploymentId"));
        assertNull(applicationProperties().getProperty("lti.deployment.id"));
    }

    @Test
    void clientIdIsEnteredByTheUserAndNotConfigured() throws IOException {
        assertThrows(NoSuchFieldException.class, () -> CbServerProperties.class.getDeclaredField("ltiClientId"));
        assertThrows(NoSuchMethodException.class, () -> CbServerProperties.class.getMethod("getLtiClientId"));
        assertNull(applicationProperties().getProperty("lti.client.id"));
    }

    @Test
    void remainingLtiPropertiesAreStillShippedInApplicationProperties() throws IOException {
        Properties properties = applicationProperties();

        assertEquals("1.3", properties.getProperty("lti.version"));
        assertNotNull(properties.getProperty("lti.tool.issuer"));
        assertNull(properties.getProperty("lti.client.id"));
    }

    @Test
    void partnerCodeGenerationSettingsDefaultToTwentyAttemptsAndFiveCharacters() throws NoSuchFieldException {
        MockEnvironment empty = new MockEnvironment();
        assertEquals("3", resolve("partnerCodeMaxAttempts", empty));
        assertEquals("5", resolve("partnerCodeLength", empty));

        MockEnvironment overridden = new MockEnvironment()
                .withProperty("partner.code.max.attempts", "30").withProperty("partner.code.length", "6");
        assertEquals("30", resolve("partnerCodeMaxAttempts", overridden));
        assertEquals("6", resolve("partnerCodeLength", overridden));
    }
}
