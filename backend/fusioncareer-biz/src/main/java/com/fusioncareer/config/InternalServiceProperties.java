package com.fusioncareer.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Configuration;

@Data
@Configuration
@ConfigurationProperties(prefix = "internal-service")
public class InternalServiceProperties {
    private String token = "";
    private String maintenanceToken = "";
}
