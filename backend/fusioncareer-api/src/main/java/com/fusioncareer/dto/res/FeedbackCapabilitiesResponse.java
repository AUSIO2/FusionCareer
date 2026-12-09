package com.fusioncareer.dto.res;

public record FeedbackCapabilitiesResponse(
        boolean readEnabled,
        boolean writeEnabled,
        boolean adminEnabled,
        boolean attachmentsEnabled) {
}
