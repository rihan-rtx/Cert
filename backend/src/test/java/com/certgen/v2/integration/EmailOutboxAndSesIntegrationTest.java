package com.certgen.v2.integration;

import com.certgen.v2.BaseIntegrationTest;
import com.certgen.v2.dto.SingleCertificateIssueRequest;
import com.certgen.v2.security.SnsMessageValidator;
import com.certgen.v2.service.*;
import com.certgen.v2.service.email.AwsSesEmailProvider;
import com.certgen.v2.service.email.EmailProvider;
import com.certgen.v2.service.email.EmailProviderConfig;
import com.certgen.v2.service.email.MockEmailProvider;
import com.certgen.v2.service.email.SmtpEmailProvider;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mock.env.MockEnvironment;

import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.Signature;
import java.security.cert.X509Certificate;
import java.time.LocalDate;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

@DisplayName("Phase 5: Transactional Outbox, SES Worker, Crash Recovery & SNS Webhooks")
public class EmailOutboxAndSesIntegrationTest extends BaseIntegrationTest {

        //
        //

        //

        //

        //

        //

        //

        //

        //

        //

        //

        //

        //

        //

        //

        //

        //

        //

        e(res
                                        

                        
                                
                                                   
                        

                                
                                                                        
                                                   
                        
        
                                                    
                                                           
                                                            
                                
                
                        

                                                           
                                        
                                   
                        

                        
                                                          
                                                                          eaper
                                        

                        
                                
                                                   
                        

                                
                                                                 @Test  
                                                   
                        
        
                                                    admin
                                                         JdbcTemplate.update("DELET
                                                            
                                
                
                        

                                                           
                                        
                                   
                        

                        
                                                          
                                                                          "INSE
                                        

                        
                                
                                                   
                        

                                
                                                                 var claimedBy  
                                                   
                        
        
                                            String status
                                                         1 = adminJdbcTemplate.quer
                                                            String.class, outbox1);
                                
                
                        

                                                           
                                        
                                   
                        

                        
                                                          
                                                  assertFalse(claimedByWorker2.
                                        

                        
                                
                                                   
                        

                                
                                                         outboxService.markSen  
                                                   
                        
        
                                @DisplayName("17. Manual 
                                                         Retry Lifecycle: Only FAIL

        void testManualRetryRestrictedStrictlyToFailedTasks() {
                                
                
                        

                                                           
                                        adminJdbcTemplate.update(
                                   
                        

                        
                                    // 1. PENDING:        
                                          assertFalse(outboxService.retryOutbox
                                        // 2. DISPATCHING: ca

                        
                                
                                                   
                        

                                
                                                 // 4. CANCELLED: cannot retry  
                                                   
                        
        
                                adminJdbcTemplate.update(
                                                         "UPDATE email_outbox SET s
                                boolean retrySuccess = outboxService.retryOutboxTask(orgId, outboxId);
                                
                
                        

                                        (                 "SELECT sta
                                assertEquals(0, ((Number) updatedRow.get("attempt_cou
                                t")).   
                        

                        @DisplayName("18. Configuration Guard: Email

        void testProductionEmailPro
        EmailProviderConfig config = new EmailProvide
        MockEnvironment prodEnv = new

        MockEnvironment shortProdEnv = new MockEnvironment();

        IllegalStateException ex1 = assert
                                                () -> config.emailProvider("mock", tru
                                , "us                 prodEnv));  

        IllegalStateException ex2 = assertThrows(IllegalStateEx
                                        () -> config.emailProvider("mock", true, "u
                        assertTrue(ex2.getMessage().contains("categorically prohibited in production"));
                                
                
                        // 3. production + provider=mock + allow-mock=

                                        () -> config.emailProvider("m
                        assertTrue(ex3.getMessage().contains("categorically prohibite
        in p
        MockEnvironment devEnv = new MockEnvironment();

        EmailProvider devProvider = config.emailProv
                        assertNotNull(devProvider); assert
                                True(devProvider instanceof MockEmailProvider);
                        // 5. test + provider=mock -> success

                        testEnv.setActiveProfiles("test");
                        EmailProvider testProvider = config.emailProvider("mock", fals
                                , "us                 testEnv);  
                        assertTrue(testProvider instanceof MockEmailProvi

                        // 6. production + provider=ses -> existin
                        EmailProvider sesProvider = config.emailProvider("ses", false,
                                "us-e                 "http://localhost:4566", null, prodEnv);  
                        assertTrue(sesProvider instanceof AwsSesEmailProvider);
        
                // 7. production + provider=smtp -> existing behavior preserved
                JavaMailSender mockMailSender = Mockito.mock(JavaMailSender.class);
                EmailProvider smtpProvider = config.emailProvider("smtp", false, "us-east-1", "", "", "",
                                mockMailSender, prodEnv);
                assertNotNull(smtpProvider);
                assertTrue(smtpProvider instanceof SmtpEmailProvider);

                // 8. Empty/missing provider fails fast in production
                IllegalStateException ex8 = assertThrows(IllegalStateException.class,
                                () -> config.emailProvider("", false, "us-east-1", "", "", "", null, prodEnv));
                assertTrue(ex8.getMessage().contains("must be configured in production"));

                // 9. Unrecognized provider fails fast in production
                IllegalStateException ex9 = assertThrows(IllegalStateException.class, () -> config
                                .emailProvider("unknown-gateway", false, "us-east-1", "", "", "", null, prodEnv));
                assertTrue(ex9.getMessage().contains("must be configured in production"));

                // 10. SES provider without region fails fast
                IllegalStateException ex10 = assertThrows(IllegalStateException.class,
                                () -> config.emailProvider("ses", false, "", "", "", "", null, prodEnv));
                assertTrue(ex10.getMessage().contains("AWS SES region"));

                // 11. SMTP provider without mailSender fails fast
                IllegalStateException ex11 = assertThrows(IllegalStateException.class,
                                () -> config.emailProvider("smtp", false, "us-east-1", "", "", "", null, prodEnv));
                assertTrue(ex11.getMessage().contains("JavaMailSender is required"));
        }
}
