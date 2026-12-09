package com.fusioncareer.dto.req;

import lombok.Data;

@Data
public class JobRecycleRequest {
    private Long id;
    private Long expectedVersion;
    private String reason;
}
