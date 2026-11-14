package com.certgen.v2.service.email;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.mail.javamail.JavaMailSender;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.sesv2.SesV2Client;

import java.net.URI;
import java.util.Arrays;

@Configuration
public class EmailProviderConfig {

    private static final Logger log = LoggerFactory.getLogger(EmailProviderConfig.class);

    @Bean
    public EmailProvider emailProvider(
            @Value("${app.email.provider:}") String configuredProvider,
            @Value("${app.email.allow-mock:false}") boolean allowMockProperty,
            @Value("${aws.ses.region:us-east-1}") String sesRegion,
            @Value("${aws.ses.access-key:}") String accessKey,
            @Value("${aws.ses.secret-key:}") String secretKey,
            @Value("${aws.ses.endpoint:}") String endpoint,
            @Autowired(required = false) JavaMailSender mailSender,
            Environment env
    ) {
        String provider = (configuredProvider != null) ? configuredProvider.trim().toLowerCase() : "";
        var activeProfiles = Arrays.asList(env.getActiveProfiles());
        boolean isProductionProfile = activeProfiles.contains("production") || activeProfiles.contains("prod");
        boolean isDevOrTestProfile = activeProfiles.contains("test") || activeProfiles.contains("dev");

        if ("ses".equals(provider)) {
            if (sesRegion == null || sesRegion.isBlank()) {
                throw new IllegalStateException("AWS SES region ('aws.ses.region') must be specified when 'app.email.provider=ses'.");
            }

            log.info("Initializing AwsSesEmailProvider in region {}", sesRegion);
            var builder = SesV2Client.builder().region(Region.of(sesRegion));

            if (!accessKey.isBlank() && !secretKey.isBlank()) {
                builder.credentialsProvider(StaticCredentialsProvider.create(
                        AwsBasicCredentials.create(accessKey, secretKey)
                ));
            }

            if (endpoint != null && !endpoint.isBlank()) {
                builder.endpointOverride(URI.create(endpoint));
            }

            return new AwsSesEmailProvider(builder.build());
        }

        if ("smtp".equals(provider)) {
            if (mailSender == null) {
                throw new IllegalStateException("JavaMailSender is required when 'app.email.provider=smtp'. Configure 'spring.mail.*' properties.");
            }
            log.info("Initializing SmtpEmailProvider");
            return new SmtpEmailProvider(mailSender);
        }

        if ("mock".equals(provider)) {
            if (isProductionProfile) {
                throw new IllegalStateException("Mock email provider is strictly and categorically prohibited in production environments. " +
                        "Explicitly configure 'app.email.provider=ses' or 'app.email.provider=smtp'.");
            }
            if (!isDevOrTestProfile && !allowMockProperty) {
                throw new IllegalStateException("Mock email provider is strictly prohibited without explicit 'app.email.allow-mock=true'. " +
                        "Explicitly configure 'app.email.provider=ses' or 'app.email.provider=smtp'.");
            }
            log.info("Initializing MockEmailProvider for local development/testing");
            return new MockEmailProvider();
        }

        // Any missing, empty, or unrecognized provider fails fast in production
        if (isProductionProfile || (!isDevOrTestProfile && !allowMockProperty)) {
            throw new IllegalStateException("Explicit and valid 'app.email.provider' ('ses' or 'smtp') must be configured in production. " +
                    "Found: '" + configuredProvider + "'.");
        }

        log.warn("No explicit email provider configured; defaulting to MockEmailProvider because non-production/test profile is active.");
        return new MockEmailProvider();
    }
}
