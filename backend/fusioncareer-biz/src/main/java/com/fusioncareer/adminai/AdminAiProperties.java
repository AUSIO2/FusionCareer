package com.fusioncareer.adminai;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Configuration;

@Data
@Configuration
@ConfigurationProperties(prefix = "admin-ai")
public class AdminAiProperties {
  private boolean enabled = false;
  private boolean proposeEnabled = false;
  private boolean applyEnabled = false;
  private boolean analyticsEnabled = false;
  private String serviceToken = "";
  private String agentServiceToken = "";
  private String contextSecret = "";
  private String agentBaseUrl = "http://127.0.0.1:8001";
  private int maxBatchItems = 100;
  private int maxScreeningItems = 500;
  private int planTtlSeconds = 1800;
  private int runLeaseSeconds = 240;

  public String getAgentServiceToken() {
    return agentServiceToken == null || agentServiceToken.isBlank()
        ? serviceToken
        : agentServiceToken;
  }
}
